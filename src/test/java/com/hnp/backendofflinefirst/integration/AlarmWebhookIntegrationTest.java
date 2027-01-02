package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.AlarmWebhookState;
import com.hnp.backendofflinefirst.domain.EntrySeverityEvaluator;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FieldValidationSupport;
import com.hnp.backendofflinefirst.domain.GenerationMode;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.Alarm;
import com.hnp.backendofflinefirst.entity.AlarmWebhookDelivery;
import com.hnp.backendofflinefirst.entity.AlarmWebhookEndpoint;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AlarmRepository;
import com.hnp.backendofflinefirst.repository.AlarmWebhookDeliveryRepository;
import com.hnp.backendofflinefirst.repository.AlarmWebhookEndpointRepository;
import com.hnp.backendofflinefirst.repository.AppSettingRepository;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.LogSheetFieldDefinitionsService;
import com.hnp.backendofflinefirst.service.alarm.AlarmEvaluationProcessor;
import com.hnp.backendofflinefirst.service.alarm.AlarmQueue;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService;
import com.hnp.backendofflinefirst.service.alarm.AlarmRuleService.RuleForm;
import com.hnp.backendofflinefirst.config.AlarmWebhookLegacyImportRunner;
import com.hnp.backendofflinefirst.service.alarm.AlarmSettings;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookDispatcher;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookEndpointService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The alarm webhook against a real HTTP receiver: a JDK {@code HttpServer} on a loopback port.
 *
 * <p>Receivers are registered through {@link AlarmWebhookEndpointService} — the panel's path
 * (V21) — and {@code app.alarm.webhook.allowed-hosts} lists {@code 127.0.0.1} exactly, so every
 * other host, {@code localhost} included, is refused here; with no list at all loopback is allowed
 * since 2026-12-14 (AlarmWebhookTargetPolicy).
 *
 * <p>Its own Spring context, with the after-commit evaluation switched ON — so one test here
 * proves the whole chain runs by itself: a round commits, its alarm is evaluated on a background
 * thread, and the event reaches the receiver, with no test code in between.
 */
class AlarmWebhookIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String KEY = "test-webhook-key-123";
    private static final long DAY = 86_400_000L;
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Received(String method, String path, String apiKey, String eventId, String eventType,
                            String contentType, String timestamp, String signature, String body) {}

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static volatile int nextStatus = 200;
    private static volatile long delayMs = 0;
    /** Run once while a POST is being answered: what another worker does in the meantime. */
    private static final java.util.concurrent.atomic.AtomicReference<Runnable> MEANWHILE = new java.util.concurrent.atomic.AtomicReference<>();
    private static final HttpServer SERVER;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        // Every path: the tests give each endpoint its own, so a request says which one it was for.
        // Only POST is a delivery. A browser on the same machine probes each new loopback port
        // with GET / and GET /json/version; counting those ended the "wait until something
        // arrived" loop before the webhook POST, and the assertion then saw the probe.
        SERVER.createContext("/", exchange -> {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                try {
                    exchange.sendResponseHeaders(404, 0);
                } catch (IOException ignored) {
                    // The probe already went away.
                } finally {
                    exchange.close();
                }
                return;
            }
            byte[] body = exchange.getRequestBody().readAllBytes();
            RECEIVED.add(new Received(exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("X-API-Key"),
                    exchange.getRequestHeaders().getFirst("X-Event-Id"),
                    exchange.getRequestHeaders().getFirst("X-Event-Type"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("X-Webhook-Timestamp"),
                    exchange.getRequestHeaders().getFirst("X-Webhook-Signature"),
                    new String(body, StandardCharsets.UTF_8)));
            Runnable meanwhile = MEANWHILE.getAndSet(null);
            if (meanwhile != null) {
                meanwhile.run();
            }
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            int status = nextStatus;
            byte[] response = (status >= 300 ? "receiver says no" : "ok").getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(status, response.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(response);
                }
            } catch (IOException ignored) {
                // The client gave up (the timeout test); nothing to answer.
            } finally {
                exchange.close();
            }
        });
        SERVER.setExecutor(Executors.newCachedThreadPool());
        SERVER.start();
    }

    @DynamicPropertySource
    static void webhook(DynamicPropertyRegistry registry) {
        registry.add("app.alarm.webhook.allowed-hosts", () -> "127.0.0.1");
        registry.add("app.alarm.webhook.max-attempts", () -> "2");
        registry.add("app.alarm.webhook.request-timeout-ms", () -> "1500");
        registry.add("app.alarm.evaluation.after-commit", () -> "true");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired UserRepository userRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetClassRepository classRepository;
    @Autowired FieldDefinitionRepository fieldRepository;
    @Autowired AssetEntryRepository assetRepository;
    @Autowired LogSheetRepository sheetRepository;
    @Autowired LogSheetEntryRepository entryRepository;
    @Autowired LogSheetFieldDefinitionsService fieldDefinitionsService;
    @Autowired AlarmRuleService ruleService;
    @Autowired AlarmQueue alarmQueue;
    @Autowired AlarmSettings alarmSettings;
    @Autowired AlarmEvaluationProcessor processor;
    @Autowired AlarmWebhookDispatcher dispatcher;
    @Autowired AlarmRepository alarmRepository;
    @Autowired AlarmWebhookDeliveryRepository deliveryRepository;
    @Autowired AlarmWebhookEndpointService endpointService;
    @Autowired AlarmWebhookEndpointRepository endpointRepository;
    @Autowired AppSettingRepository appSettingRepository;
    @Autowired AlarmWebhookTargetPolicy targetPolicy;
    @Autowired com.hnp.backendofflinefirst.service.AppSettingsService appSettingsService;
    @Autowired org.springframework.web.context.WebApplicationContext context;

    private final List<Long> sheetIds = new ArrayList<>();
    private Long parentUnit;
    private Long unit;
    private Long classId;
    private Long tempField;
    private Long asset;
    private String assetCode;
    private Long locationId;
    private Long subFunctionId;
    private User supervisor;
    private User parentSupervisor;
    private List<FieldDefinitionSnapshot> snapshot;
    private long t0;
    private final List<Long> endpointIds = new ArrayList<>();
    private final List<User> extraUsers = new ArrayList<>();
    /** Who completes the rounds {@link #saveRound} writes; nobody unless a test says so. */
    private Long completedBy;
    private Long endpointId;
    private String signingSecret;
    private String suffix;

    @BeforeEach
    void setUp() {
        RECEIVED.clear();
        nextStatus = 200;
        delayMs = 0;
        MEANWHILE.set(null);
        t0 = System.currentTimeMillis() - 30 * DAY;
        seed();
        var primary = endpoint("اصلی", "/hook", KEY, null, true, true);
        endpointId = primary.endpoint().getId();
        signingSecret = primary.signingSecret();
    }

    @AfterEach
    void tearDown() {
        // Let any background pass finish before rows disappear under it.
        processor.drain();
        dispatcher.drain();
        // Receivers first: one that lists rules holds a RESTRICT key on them.
        for (Long id : endpointIds) {
            jdbc.update("DELETE FROM alarm_webhook_deliveries WHERE endpoint_id = ?", id);
            jdbc.update("DELETE FROM alarm_webhook_endpoints WHERE id = ?", id);
        }
        jdbc.update("DELETE FROM alarms WHERE asset_id = ?", asset);
        jdbc.query("""
                SELECT DISTINCT arf.alarm_rule_id FROM alarm_rule_fields arf
                JOIN field_definitions fd ON fd.id = arf.field_definition_id
                WHERE fd.class_id = ?
                """, rs -> {
            long ruleId = rs.getLong(1);
            jdbc.update("DELETE FROM alarms WHERE alarm_rule_id = ?", ruleId);
            jdbc.update("DELETE FROM alarm_rules WHERE id = ?", ruleId);
        }, classId);
        for (Long sheetId : sheetIds) {
            jdbc.update("DELETE FROM alarm_evaluation_requests WHERE log_sheet_id = ?", sheetId);
            jdbc.update("DELETE FROM log_sheet_entries WHERE log_sheet_id = ?", sheetId);
            purge(jdbc, "DELETE FROM log_sheets WHERE id = ?", sheetId);
        }
        jdbc.update("DELETE FROM asset_entries WHERE id = ?", asset);
        jdbc.update("DELETE FROM field_definitions WHERE class_id = ?", classId);
        jdbc.update("DELETE FROM asset_classes WHERE id = ?", classId);
        jdbc.update("DELETE FROM sub_functions WHERE id = ?", subFunctionId);
        jdbc.update("DELETE FROM locations WHERE id = ?", locationId);
        List<User> people = new ArrayList<>(extraUsers);
        people.addAll(List.of(supervisor, parentSupervisor));
        for (User u : people) {
            jdbc.update("DELETE FROM unit_supervisors WHERE user_id = ?", u.getId());
            jdbc.update("DELETE FROM users WHERE id = ?", u.getId());
        }
        jdbc.update("DELETE FROM operational_units WHERE id = ?", unit);
        jdbc.update("DELETE FROM operational_units WHERE id = ?", parentUnit);
        jdbc.update("DELETE FROM alarm_webhook_deliveries WHERE endpoint_name LIKE ?", "%" + suffix);
        delayMs = 0;
        nextStatus = 200;
    }

    @Test
    void aRaisedAlarmIsPostedWithTheKeyAndEverythingTheReceiverNeeds() throws Exception {
        rule("DANGER");
        Long sheet = round(1, 120);
        Alarm alarm = liveAlarm();
        AlarmWebhookDelivery queued = onlyDelivery(alarm);
        assertThat(queued.getState()).isEqualTo(AlarmWebhookState.PENDING);

        dispatcher.drain();

        assertThat(RECEIVED).hasSize(1);
        Received request = RECEIVED.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.apiKey()).isEqualTo(KEY);
        assertThat(request.eventType()).isEqualTo("ALARM_RAISED");
        assertThat(request.eventId()).isEqualTo(queued.getEventId());
        assertThat(request.contentType()).startsWith("application/json");

        JsonNode body = JSON.readTree(request.body());
        assertThat(body.get("eventId").asText()).isEqualTo(queued.getEventId());
        assertThat(body.get("alarm").get("id").asLong()).isEqualTo(alarm.getId());
        assertThat(body.get("alarm").get("severity").asText()).isEqualTo("DANGER");
        assertThat(body.get("alarm").get("expectedAction").asText()).isEqualTo("اعزام مکانیک");
        assertThat(body.get("alarm").get("panelPath").asText()).isEqualTo("/alarms/" + alarm.getId());
        assertThat(body.get("alarm").get("rule").get("name").asText()).isEqualTo("دمای پمپ");
        assertThat(body.get("alarm").get("rule").get("scope").asText()).isEqualTo("FIELDS");
        assertThat(body.get("field").get("key").asText()).isEqualTo("temp");
        assertThat(body.get("asset").get("code").asText()).isEqualTo(assetCode);
        // 2026-12-13: where the asset sits, by code. This one hangs from a location directly, so
        // there is no main function and no system — and those keys are absent, not null.
        assertThat(body.get("asset").get("subFunctionCode").asText()).isEqualTo("WHSF-" + suffix);
        assertThat(body.get("asset").get("subFunctionTag").asText()).isEqualTo("NFC-WHSF-" + suffix);
        assertThat(body.get("asset").get("locationCode").asText()).isEqualTo("WHLOC-" + suffix);
        assertThat(body.get("asset").has("mainFunctionCode")).isFalse();
        assertThat(body.get("asset").has("systemCode")).isFalse();
        assertThat(body.get("logSheet").get("id").asLong()).isEqualTo(sheet);
        assertThat(body.get("readings").get(0).get("value").asText()).isEqualTo("120");

        JsonNode units = body.get("operationalUnits");
        JsonNode responsible = unitWithRelation(units, "RESPONSIBLE");
        assertThat(responsible.get("id").asLong()).isEqualTo(unit);
        assertThat(responsible.get("supervisors").get(0).get("personnelCode").asText())
                .isEqualTo(supervisor.getPersonnelCode());
        assertThat(responsible.get("supervisors").get(0).get("phoneNumber").asText())
                .isEqualTo(supervisor.getPhoneNumber());
        assertThat(responsible.get("supervisors").get(0).has("id"))
                .as("no internal user id leaves the system").isFalse();
        JsonNode parent = unitWithRelation(units, "PARENT_OF_RESPONSIBLE");
        assertThat(parent.get("id").asLong()).isEqualTo(parentUnit);
        assertThat(parent.get("supervisors").get(0).get("username").asText())
                .isEqualTo(parentSupervisor.getUsername());

        AlarmWebhookDelivery delivered = deliveryRepository.findById(queued.getId()).orElseThrow();
        assertThat(delivered.getState()).isEqualTo(AlarmWebhookState.DELIVERED);
        assertThat(delivered.getAttempts()).isEqualTo(1);
        assertThat(delivered.getDeliveredAt()).isNotNull();
        assertThat(delivered.getPayload()).doesNotContain(KEY);
    }

    @Test
    void aReceiverErrorIsRetriedThenLeftFailedAndCanBeResent() {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        nextStatus = 500;

        dispatcher.drain();
        AlarmWebhookDelivery first = deliveryRepository.findById(id).orElseThrow();
        assertThat(first.getState()).isEqualTo(AlarmWebhookState.PENDING);
        assertThat(first.getAttempts()).isEqualTo(1);
        assertThat(first.getLastStatusCode()).isEqualTo(500);
        // The status code, never the body: the address is typed in the panel, and the delivery
        // log must not become a way to read whatever answers there (V21).
        assertThat(first.getLastError()).isEqualTo("HTTP 500").doesNotContain("receiver says no");
        assertThat(first.getNextAttemptAt()).isGreaterThan(System.currentTimeMillis());

        jdbc.update("UPDATE alarm_webhook_deliveries SET next_attempt_at = 0 WHERE id = ?", id);
        dispatcher.drain();
        AlarmWebhookDelivery gaveUp = deliveryRepository.findById(id).orElseThrow();
        assertThat(gaveUp.getState()).as("max-attempts is 2 in this context").isEqualTo(AlarmWebhookState.FAILED);
        assertThat(gaveUp.getAttempts()).isEqualTo(2);

        jdbc.update("UPDATE alarm_webhook_deliveries SET next_attempt_at = 0 WHERE id = ?", id);
        dispatcher.drain();
        assertThat(RECEIVED).as("a FAILED delivery is not retried on its own").hasSize(2);

        nextStatus = 200;
        dispatcher.retry(id);
        dispatcher.drain();
        assertThat(deliveryRepository.findById(id).orElseThrow().getState()).isEqualTo(AlarmWebhookState.DELIVERED);
    }

    @Test
    void aHungReceiverTimesOutInsteadOfHoldingTheSender() {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        delayMs = 4_000;

        long started = System.currentTimeMillis();
        dispatcher.drain();
        long took = System.currentTimeMillis() - started;

        assertThat(took).as("request-timeout-ms is 1500").isLessThan(3_500);
        AlarmWebhookDelivery row = deliveryRepository.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(AlarmWebhookState.PENDING);
        assertThat(row.getLastError()).containsIgnoringCase("timeout");
    }

    /**
     * Every {@code @Scheduled} method in this application shares ONE thread (docs/jobs.md §1). A
     * scheduled webhook pass that did the POSTs itself would hold log-sheet generation and expiry
     * for as long as a dead receiver took to time out — so the schedule may only hand the work to
     * the webhook's own thread, and must return at once.
     */
    @Test
    void theScheduledPassNeverHoldsTheSharedSchedulerThread() throws Exception {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        delayMs = 4_000;

        long started = System.currentTimeMillis();
        dispatcher.scheduledNudge();
        long took = System.currentTimeMillis() - started;

        assertThat(took).as("the scheduler thread is handed back immediately").isLessThan(500);
        // The work still happens, on the webhook thread.
        long deadline = System.currentTimeMillis() + 10_000;
        while (RECEIVED.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertThat(RECEIVED).hasSize(1);
        delayMs = 0;
        dispatcher.drain(); // waits for the background pass to finish before cleanup
        assertThat(deliveryRepository.findById(id)).isPresent();
    }

    @Test
    void anEscalationIsPostedAsItsOwnEvent() throws Exception {
        rule("WARNING");
        round(1, 85);
        dispatcher.drain();
        round(2, 120);
        dispatcher.drain();

        assertThat(RECEIVED).extracting(Received::eventType)
                .containsExactly("ALARM_RAISED", "ALARM_ESCALATED");
        JsonNode escalated = JSON.readTree(RECEIVED.get(1).body());
        assertThat(escalated.get("alarm").get("severity").asText()).isEqualTo("DANGER");
        assertThat(escalated.get("alarm").get("occurrenceCount").asInt()).isEqualTo(2);
        assertThat(RECEIVED.get(0).eventId()).isNotEqualTo(RECEIVED.get(1).eventId());
    }

    @Test
    void theWholeChainRunsByItselfOnceTheRoundCommits() throws Exception {
        // The one test that wants the event nudge. Everywhere else in this class it stays off
        // (application-test.properties): `round()` evaluates synchronously, and a webhook thread
        // woken by that evaluation once delivered before a test could delete its receiver.
        org.springframework.test.util.ReflectionTestUtils.setField(alarmSettings, "webhookImmediate", true);
        try {
            rule("DANGER");
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            Long sheetId = tx.execute(status -> {
                Long id = saveRound(1, 120);
                // Exactly what a completion path does inside its own transaction.
                alarmQueue.request(id, "COMPLETED");
                return id;
            });

            long deadline = System.currentTimeMillis() + 20_000;
            while (RECEIVED.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(100);
            }
            assertThat(RECEIVED).as("evaluated and delivered after commit with no test code in between")
                    .hasSize(1);
            JsonNode body = JSON.readTree(RECEIVED.get(0).body());
            assertThat(body.get("logSheet").get("id").asLong()).isEqualTo(sheetId);
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(alarmSettings, "webhookImmediate", false);
        }
    }

    // ── V21: receivers registered in the panel ───────────────────────────────

    /**
     * The signature a receiver recomputes: HMAC-SHA256 of «timestamp.body» under the secret it was
     * given once, in hex. Checked here against the exact bytes the receiver got.
     */
    @Test
    void everyRequestIsSignedWithTheEndpointsSecretOverTheTimestampAndTheExactBody() throws Exception {
        rule("DANGER");
        round(1, 120);
        dispatcher.drain();

        Received request = RECEIVED.get(0);
        assertThat(request.timestamp()).matches("\\d{10}");
        assertThat(Math.abs(Long.parseLong(request.timestamp()) - System.currentTimeMillis() / 1000))
                .isLessThan(60);
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = java.util.HexFormat.of().formatHex(mac.doFinal(
                (request.timestamp() + "." + request.body()).getBytes(StandardCharsets.UTF_8)));
        assertThat(request.signature()).isEqualTo("sha256=" + expected);
        assertThat(request.body()).doesNotContain(signingSecret);
        assertThat(request.apiKey()).isEqualTo(KEY);
    }

    @Test
    void oneEventReachesEveryActiveSubscriberAsItsOwnDeliveryWithTheSameEventId() throws Exception {
        endpoint("بی‌تلفن", "/second", null, null, false, true);
        rule("DANGER");
        round(1, 120);
        List<AlarmWebhookDelivery> rows = deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId());
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(AlarmWebhookDelivery::getEventId).containsOnly(rows.get(0).getEventId());

        dispatcher.drain();

        assertThat(RECEIVED).extracting(Received::path).containsExactlyInAnyOrder("/hook", "/second");
        Received second = RECEIVED.stream().filter(r -> r.path().equals("/second")).findFirst().orElseThrow();
        assertThat(second.apiKey()).as("no key configured on that endpoint").isNull();
        JsonNode supervisors = unitWithRelation(JSON.readTree(second.body()).get("operationalUnits"), "RESPONSIBLE")
                .get("supervisors").get(0);
        assertThat(supervisors.has("phoneNumber")).as("contact details switched off for that receiver").isFalse();
        Received first = RECEIVED.stream().filter(r -> r.path().equals("/hook")).findFirst().orElseThrow();
        assertThat(unitWithRelation(JSON.readTree(first.body()).get("operationalUnits"), "RESPONSIBLE")
                .get("supervisors").get(0).get("phoneNumber").asText()).isEqualTo(supervisor.getPhoneNumber());
    }

    @Test
    void aReceiverDownDoesNotHoldBackAReceiverUp() {
        endpoint("سالم", "/second", null, null, true, true);
        rule("DANGER");
        round(1, 120);
        List<AlarmWebhookDelivery> rows = deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId());
        // «Down»: nothing listens on port 1, so the connection is refused.
        jdbc.update("UPDATE alarm_webhook_endpoints SET url = ? WHERE id = ?", "http://127.0.0.1:1/hook", endpointId);

        dispatcher.drain();

        AlarmWebhookDelivery toDown = rows.stream().filter(r -> r.getEndpointId().equals(endpointId)).findFirst().orElseThrow();
        AlarmWebhookDelivery toUp = rows.stream().filter(r -> !r.getEndpointId().equals(endpointId)).findFirst().orElseThrow();
        assertThat(deliveryRepository.findById(toUp.getId()).orElseThrow().getState()).isEqualTo(AlarmWebhookState.DELIVERED);
        AlarmWebhookDelivery down = deliveryRepository.findById(toDown.getId()).orElseThrow();
        assertThat(down.getState()).isEqualTo(AlarmWebhookState.PENDING);
        assertThat(down.getLastError()).isNotBlank();
    }

    @Test
    void anEndpointReceivesOnlyTheEventsItSubscribedTo() {
        jdbc.update("UPDATE alarm_webhook_endpoints SET event_types = 'ALARM_ESCALATED' WHERE id = ?", endpointId);
        rule("WARNING");
        round(1, 85);
        assertThat(deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId()))
                .as("ALARM_RAISED is not subscribed").isEmpty();
        round(2, 120);
        assertThat(deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId()))
                .extracting(AlarmWebhookDelivery::getEventType).containsExactly("ALARM_ESCALATED");
    }

    @Test
    void aPausedEndpointIsQueuedNothingNewAndItsWaitingDeliveriesGoOutWhenItIsResumed() {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        jdbc.update("UPDATE alarm_webhook_endpoints SET active = FALSE WHERE id = ?", endpointId);

        dispatcher.drain();
        AlarmWebhookDelivery waiting = deliveryRepository.findById(id).orElseThrow();
        assertThat(RECEIVED).isEmpty();
        assertThat(waiting.getState()).isEqualTo(AlarmWebhookState.PENDING);
        assertThat(waiting.getAttempts()).as("not claimed, not attempted").isZero();

        var current = endpointRepository.findById(endpointId).orElseThrow();
        endpointService.update(endpointId, new AlarmWebhookEndpointService.Form(current.getName(), current.getUrl(),
                null, false, true, null, true), supervisor.getId());
        dispatcher.drain();
        assertThat(deliveryRepository.findById(id).orElseThrow().getState()).isEqualTo(AlarmWebhookState.DELIVERED);
    }

    @Test
    void deletingAnEndpointFailsWhatWaitedForItAndKeepsTheRecordUnderItsName() {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        String name = endpointRepository.findById(endpointId).orElseThrow().getName();

        endpointService.delete(endpointId, supervisor.getId());
        endpointIds.remove(endpointId);

        AlarmWebhookDelivery row = deliveryRepository.findById(id).orElseThrow();
        assertThat(row.getState()).isEqualTo(AlarmWebhookState.FAILED);
        assertThat(row.getEndpointId()).isNull();
        assertThat(row.getEndpointName()).isEqualTo(name);
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> dispatcher.retry(id)))
                .as("nowhere to resend it").isInstanceOf(IllegalStateException.class);
        assertThat(deliveryRepository.findById(id).orElseThrow().getState()).isEqualTo(AlarmWebhookState.FAILED);
    }

    @Test
    void theTestButtonSendsOneSignedTestRequestToThatEndpointOnly() throws Exception {
        endpoint("دوم", "/second", null, null, true, true);
        AlarmWebhookDelivery queued = endpointService.queueTest(endpointId, supervisor.getId());
        dispatcher.drain();

        assertThat(RECEIVED).hasSize(1);
        Received request = RECEIVED.get(0);
        assertThat(request.path()).isEqualTo("/hook");
        assertThat(request.eventType()).isEqualTo("WEBHOOK_TEST");
        assertThat(JSON.readTree(request.body()).get("eventType").asText()).isEqualTo("WEBHOOK_TEST");
        assertThat(request.signature()).startsWith("sha256=");
        assertThat(deliveryRepository.findById(queued.getId()).orElseThrow().getState())
                .isEqualTo(AlarmWebhookState.DELIVERED);
    }

    @Test
    void aRegeneratedSecretSignsTheVeryNextRequest() throws Exception {
        String fresh = endpointService.regenerateSecret(endpointId, supervisor.getId()).signingSecret();
        assertThat(fresh).startsWith("whsec_").isNotEqualTo(signingSecret);
        endpointService.queueTest(endpointId, supervisor.getId());
        dispatcher.drain();

        Received request = RECEIVED.get(0);
        assertThat(request.signature()).isEqualTo("sha256=" + AlarmWebhookDispatcher.signature(
                fresh, request.timestamp(), request.body().getBytes(StandardCharsets.UTF_8)));
    }

    /** The allow-list in force here is «127.0.0.1» exactly; the address rules are AlarmWebhookTargetPolicyTest's. */
    @Test
    void anAddressOutsideTheAllowListIsRefusedAtSave() {
        var form = new AlarmWebhookEndpointService.Form("داخلی " + suffix, "http://localhost:8081/actuator",
                null, false, true, null, true);
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> endpointService.create(form, supervisor.getId())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Webhook host is not in app.alarm.webhook.allowed-hosts.");
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> endpointService.create(
                new AlarmWebhookEndpointService.Form("متادیتا " + suffix, "http://169.254.169.254/latest/meta-data",
                        null, false, true, null, true), supervisor.getId())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> endpointService.create(
                new AlarmWebhookEndpointService.Form("رمز در نشانی " + suffix, "http://user:pass@127.0.0.1/hook",
                        null, false, true, null, true), supervisor.getId())))
                .hasMessage("Webhook URL must not contain a user name or password.");
    }

    @Test
    void aTargetThatBecomesForbiddenAfterItWasSavedIsRefusedBeforeTheRequest() {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        // Saved while allowed, then re-pointed behind the panel's back (as a DNS change would).
        jdbc.update("UPDATE alarm_webhook_endpoints SET url = 'http://localhost:1/hook' WHERE id = ?", endpointId);

        dispatcher.drain();

        assertThat(RECEIVED).isEmpty();
        AlarmWebhookDelivery row = deliveryRepository.findById(id).orElseThrow();
        assertThat(row.getLastError()).isEqualTo("Webhook host is not in app.alarm.webhook.allowed-hosts.");
        assertThat(row.getLastStatusCode()).isNull();
    }

    /**
     * The pre-V21 address in configuration becomes an endpoint once, and what was queued for it is
     * attached rather than lost. Run against a runner built here, with the old values set, so the
     * shared database's own marker (written when this context started) does not decide it.
     */
    @Test
    void theConfiguredAddressIsImportedOnceAndWaitingDeliveriesFollowIt() {
        String marker = AlarmWebhookLegacyImportRunner.MARKER;
        var savedMarker = appSettingRepository.findById(marker).orElse(null);
        appSettingRepository.deleteById(marker);
        String legacyName = AlarmWebhookLegacyImportRunner.IMPORTED_NAME;
        jdbc.update("DELETE FROM alarm_webhook_endpoints WHERE name = ?", legacyName);

        AlarmWebhookDelivery waiting = new AlarmWebhookDelivery();
        waiting.setEventId(UUID.randomUUID().toString());
        waiting.setEventType("ALARM_RAISED");
        waiting.setPayload("{}");
        waiting.setState(AlarmWebhookState.PENDING);
        waiting.setNextAttemptAt(0L);
        waiting.setCreatedAt(System.currentTimeMillis());
        Long waitingId = deliveryRepository.save(waiting).getId();

        AlarmSettings legacy = new AlarmSettings();
        org.springframework.test.util.ReflectionTestUtils.setField(legacy, "legacyWebhookUrl",
                "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/legacy");
        org.springframework.test.util.ReflectionTestUtils.setField(legacy, "legacyWebhookApiKey", "legacy-key");
        org.springframework.test.util.ReflectionTestUtils.setField(legacy, "legacyIncludeContactDetails", false);
        AlarmWebhookLegacyImportRunner runner = new AlarmWebhookLegacyImportRunner(
                legacy, appSettingRepository, endpointRepository, deliveryRepository, targetPolicy);
        try {
            AlarmWebhookEndpoint imported = new TransactionTemplate(transactionManager).execute(status -> runner.importOnce());
            assertThat(imported).isNotNull();
            endpointIds.add(imported.getId());
            var stored = endpointRepository.findById(imported.getId()).orElseThrow();
            assertThat(stored.getName()).isEqualTo(legacyName);
            assertThat(stored.getApiKey()).isEqualTo("legacy-key");
            assertThat(stored.isIncludeContactDetails()).isFalse();
            assertThat(stored.getSigningSecret()).startsWith("whsec_");
            AlarmWebhookDelivery attached = deliveryRepository.findById(waitingId).orElseThrow();
            assertThat(attached.getEndpointId()).isEqualTo(imported.getId());
            assertThat(attached.getEndpointName()).isEqualTo(legacyName);

            AlarmWebhookEndpoint again = new TransactionTemplate(transactionManager).execute(status -> runner.importOnce());
            assertThat(again).as("once per database: deleting it in the panel must be final").isNull();
        } finally {
            jdbc.update("DELETE FROM alarm_webhook_deliveries WHERE id = ?", waitingId);
            appSettingRepository.deleteById(marker);
            if (savedMarker != null) {
                appSettingRepository.save(savedMarker);
            }
        }
    }

    // ── V21: which alarms a receiver is for ──────────────────────────────────

    /**
     * The requirement as stated: every alarm to the general receiver, and the alarm of one
     * sensitive parameter's rule ALSO to a second receiver. A receiver listing a different rule
     * gets nothing from this alarm.
     */
    @Test
    void aSensitiveRuleReachesItsOwnReceiverAsWellAsTheGeneralOne() {
        Long sensitive = rule("DANGER");
        Long unrelated = otherRule();
        selectiveEndpoint("حساس", "/sensitive", List.of(sensitive));
        selectiveEndpoint("نامربوط", "/unrelated", List.of(unrelated));

        round(1, 120);
        List<AlarmWebhookDelivery> rows = deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId());
        assertThat(rows).extracting(AlarmWebhookDelivery::getEndpointName)
                .containsExactlyInAnyOrder("اصلی " + suffix, "حساس " + suffix);

        dispatcher.drain();
        assertThat(RECEIVED).extracting(Received::path).containsExactlyInAnyOrder("/hook", "/sensitive");
        assertThat(RECEIVED).extracting(Received::eventId).containsOnly(rows.get(0).getEventId());
    }

    @Test
    void aReceiverForSelectedRulesMustNameAtLeastOne() {
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> selectiveEndpoint("هیچ", "/none", List.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Select at least one alarm rule for this webhook.");
        assertThat(org.assertj.core.api.Assertions.catchThrowable(
                () -> selectiveEndpoint("ناموجود", "/none", List.of(Long.MAX_VALUE))))
                .hasMessage("Alarm rule not found.");
    }

    @Test
    void aRuleAReceiverListsCannotBeDeletedUntilTheReceiverLetsGoOfIt() {
        Long rule = otherRule();
        var receiver = selectiveEndpoint("فشار", "/pressure", List.of(rule));

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> ruleService.delete(rule)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("فشار " + suffix);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alarm_rules WHERE id = ?", Long.class, rule)).isOne();

        var current = endpointRepository.findById(receiver.endpoint().getId()).orElseThrow();
        endpointService.update(current.getId(), new AlarmWebhookEndpointService.Form(current.getName(),
                current.getUrl(), null, false, true, null, true), supervisor.getId());
        ruleService.delete(rule);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alarm_rules WHERE id = ?", Long.class, rule)).isZero();
    }

    @Test
    void deletingAReceiverTakesItsRuleListAndNothingElse() {
        Long rule = otherRule();
        var receiver = selectiveEndpoint("موقت", "/temp", List.of(rule));
        endpointService.delete(receiver.endpoint().getId(), supervisor.getId());
        endpointIds.remove(receiver.endpoint().getId());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alarm_webhook_endpoint_rules WHERE alarm_rule_id = ?",
                Long.class, rule)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alarm_rules WHERE id = ?", Long.class, rule))
                .as("the rule itself is untouched").isOne();
    }

    // ── Plumbing ─────────────────────────────────────────────────────────────

    private AlarmWebhookEndpointService.WithSecret endpoint(String name, String path, String apiKey,
                                                            List<String> events, boolean contact, boolean active) {
        var created = endpointService.create(new AlarmWebhookEndpointService.Form(name + " " + suffix,
                "http://127.0.0.1:" + SERVER.getAddress().getPort() + path, apiKey, false, contact, events, active),
                supervisor.getId());
        endpointIds.add(created.endpoint().getId());
        return created;
    }

    private static JsonNode unitWithRelation(JsonNode units, String relation) {
        for (JsonNode unit : units) {
            if (relation.equals(unit.get("relation").asText())) {
                return unit;
            }
        }
        throw new AssertionError("no unit with relation " + relation + " in " + units);
    }

    /** One due delivery nothing has tried, copied from a real one. */
    private Long queued(AlarmWebhookDelivery like) {
        return jdbc.queryForObject("""
                INSERT INTO alarm_webhook_deliveries (event_id, endpoint_id, endpoint_name, alarm_id, event_type, payload, state, attempts, next_attempt_at, created_at)
                SELECT gen_random_uuid()::text, endpoint_id, endpoint_name, alarm_id, event_type, payload, 'PENDING', 0, 0, created_at
                FROM alarm_webhook_deliveries WHERE id = ? RETURNING id""", Long.class, like.getId());
    }

    @Test
    @DisplayName("two workers (R-84): the rows behind a slow POST go out once through the other, and a late failure leaves its attempt alone")
    void twoWorkersShareTheQueue() throws Exception {
        rule("DANGER");
        round(1, 120);
        AlarmWebhookDelivery sent = onlyDelivery(liveAlarm());
        dispatcher.drain();
        RECEIVED.clear();
        AlarmWebhookDispatcher other = context.getAutowireCapableBeanFactory().createBean(AlarmWebhookDispatcher.class);

        List<Long> rows = List.of(queued(sent), queued(sent), queued(sent));
        int[] byOther = new int[1];
        MEANWHILE.set(() -> byOther[0] = other.drain());
        assertThat(dispatcher.drain()).isEqualTo(1);
        assertThat(byOther[0]).isEqualTo(2);
        assertThat(RECEIVED).extracting(Received::eventId).doesNotHaveDuplicates().hasSize(3);
        assertThat(rows).allSatisfy(id -> {
            AlarmWebhookDelivery row = deliveryRepository.findById(id).orElseThrow();
            assertThat(row.getState()).isEqualTo(AlarmWebhookState.DELIVERED);
            assertThat(row.getAttempts()).isEqualTo(1);
        });

        Long late = queued(sent);
        long leased = System.currentTimeMillis() + 600_000;
        nextStatus = 500;
        MEANWHILE.set(() -> jdbc.update("UPDATE alarm_webhook_deliveries SET attempts = attempts + 1, last_attempt_at = last_attempt_at + 1, "
                + "next_attempt_at = ? WHERE id = ?", leased, late));
        dispatcher.drain();
        AlarmWebhookDelivery row = deliveryRepository.findById(late).orElseThrow();
        assertThat(row.getState()).isEqualTo(AlarmWebhookState.PENDING);
        assertThat(row.getNextAttemptAt()).isEqualTo(leased);
        assertThat(row.getLastError()).isNull();
    }

    private Alarm liveAlarm() {
        return alarmRepository.findLive(asset, tempField).orElseThrow();
    }

    private AlarmWebhookDelivery onlyDelivery(Alarm alarm) {
        List<AlarmWebhookDelivery> rows = deliveryRepository.findByAlarmIdOrderByIdAsc(alarm.getId());
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private Long rule(String trigger) {
        return ruleService.create(new RuleForm("دمای پمپ", "FIELDS", List.of(tempField), trigger, 1, 1, null,
                "HIGH", "اعزام مکانیک", true), supervisor.getId()).getId();
    }

    /** A second rule, on a second parameter of the same class — one that raises nothing here. */
    private Long otherRule() {
        long now = System.currentTimeMillis();
        FieldDefinition field = new FieldDefinition();
        field.setClassId(classId);
        field.setKey("pressure");
        field.setLabel("فشار");
        field.setDataType("number");
        field.setRequired(false);
        field.setOrder(2);
        field.setVersion(1);
        field.setCreatedAt(now);
        field.setUpdatedAt(now);
        Long fieldId = fieldRepository.save(field).getId();
        return ruleService.create(new RuleForm("فشار دیگ", "FIELDS", List.of(fieldId), "DANGER", 1, 1, null,
                "HIGH", "بررسی فشار", true), supervisor.getId()).getId();
    }

    private AlarmWebhookEndpointService.WithSecret selectiveEndpoint(String name, String path, List<Long> ruleIds) {
        var created = endpointService.create(new AlarmWebhookEndpointService.Form(name + " " + suffix,
                "http://127.0.0.1:" + SERVER.getAddress().getPort() + path, null, false, true, null, true,
                com.hnp.backendofflinefirst.domain.AlarmWebhookRuleScope.SELECTED, ruleIds),
                supervisor.getId());
        endpointIds.add(created.endpoint().getId());
        return created;
    }

    /** A finished round, queued and evaluated synchronously — no after-commit nudge outside a transaction. */
    private Long round(int dayNumber, Object temp) {
        Long sheetId = saveRound(dayNumber, temp);
        alarmQueue.request(sheetId, "COMPLETED");
        processor.drain();
        return sheetId;
    }

    private Long saveRound(int dayNumber, Object temp) {
        long completedAt = t0 + dayNumber * DAY;
        LogSheet sheet = new LogSheet();
        sheet.setTemplateName("راند وب‌هوک");
        sheet.setScopeSummary("webhook test");
        sheet.setOperationalUnitId(unit);
        sheet.setStatus(LogSheetStatus.SUBMITTED);
        sheet.setOrigin(GenerationMode.MANUAL);
        sheet.setFieldDefinitionsSnapshot(snapshot);
        sheet.setCompletedAt(completedAt);
        sheet.setCompletedByUserId(completedBy);
        sheet.setSubmittedAt(completedAt + 1_000L);
        sheet.setSyncStatus("SYNCED");
        sheet.setCreatedAt(completedAt - DAY / 2);
        sheet.setUpdatedAt(completedAt);
        Long sheetId = sheetRepository.save(sheet).getId();
        sheetIds.add(sheetId);

        LogSheetEntry entry = new LogSheetEntry();
        entry.setLogSheetId(sheetId);
        entry.setAssetId(asset);
        entry.setAssetName("پمپ وب‌هوک");
        entry.setClassId(classId);
        Map<String, Object> values = new HashMap<>();
        values.put("temp", temp);
        entry.setFormData(values);
        entry.setCreatedAt(completedAt - 1_000L);
        entry.setUpdatedAt(completedAt - 500L);
        EntrySeverityEvaluator.apply(entry, FieldDefinitionSnapshot.toFieldDefinitions(snapshot));
        entryRepository.save(entry);
        return sheetId;
    }

    private void seed() {
        long now = System.currentTimeMillis();
        suffix = now + UUID.randomUUID().toString().substring(0, 6);

        OperationalUnit parent = new OperationalUnit();
        parent.setCode("WHP-" + suffix);
        parent.setName("واحد مادر وب‌هوک");
        parent.setCreatedAt(now);
        parent.setUpdatedAt(now);
        parentUnit = unitRepository.save(parent).getId();
        OperationalUnit child = new OperationalUnit();
        child.setCode("WHU-" + suffix);
        child.setName("واحد وب‌هوک");
        child.setParentId(parentUnit);
        child.setCreatedAt(now);
        child.setUpdatedAt(now);
        unit = unitRepository.save(child).getId();

        supervisor = saveUser("wh-sup-" + suffix, "سرپرست وب‌هوک", "09120001234");
        parentSupervisor = saveUser("wh-psup-" + suffix, "سرپرست مادر", "09120005678");
        // Main supervisors: named whatever the shift, so the tests about anything else see them.
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id, is_primary) VALUES (?, ?, TRUE)", unit, supervisor.getId());
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id, is_primary) VALUES (?, ?, TRUE)", parentUnit, parentSupervisor.getId());

        Location location = new Location();
        location.setCode("WHLOC-" + suffix);
        location.setName("Webhook Hall");
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        locationId = locationRepository.save(location).getId();
        SubFunction subFunction = new SubFunction();
        subFunction.setCode("WHSF-" + suffix);
        subFunction.setName("WHSF-" + suffix);
        subFunction.setTag("NFC-WHSF-" + suffix);
        subFunction.setCreatedAt(now);
        subFunction.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(subFunction, AssetHierarchyService.SCOPE_LOCATION, locationId);
        subFunctionId = hierarchyService.saveSubFunction(subFunction).getId();

        AssetClass assetClass = new AssetClass();
        assetClass.setName("پمپ وب‌هوک " + suffix);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        classId = classRepository.save(assetClass).getId();

        Map<String, Object> warning = new HashMap<>();
        warning.put(FieldValidationSupport.KEY_MIN, 0d);
        warning.put(FieldValidationSupport.KEY_MAX, 80d);
        Map<String, Object> danger = new HashMap<>();
        danger.put(FieldValidationSupport.KEY_MIN, 0d);
        danger.put(FieldValidationSupport.KEY_MAX, 100d);
        Map<String, Object> validation = new HashMap<>();
        validation.put(FieldValidationSupport.KEY_WARNING, warning);
        validation.put(FieldValidationSupport.KEY_DANGER, danger);
        FieldDefinition field = new FieldDefinition();
        field.setClassId(classId);
        field.setKey("temp");
        field.setLabel("دما");
        field.setDataType("number");
        field.setUnit("°C");
        field.setRequired(false);
        field.setOrder(1);
        field.setVersion(1);
        field.setValidation(validation);
        field.setCreatedAt(now);
        field.setUpdatedAt(now);
        tempField = fieldRepository.save(field).getId();

        assetCode = "WHA-" + suffix;
        AssetEntry entry = new AssetEntry();
        entry.setAssetCode(assetCode);
        entry.setAssetName("پمپ وب‌هوک");
        entry.setClassId(classId);
        entry.setSubFunctionId(subFunctionId);
        entry.setNfcTagId("NFC-" + assetCode);
        entry.setCreatedAt(now);
        entry.setUpdatedAt(now);
        asset = assetRepository.save(entry).getId();

        snapshot = fieldDefinitionsService.captureSnapshot(classId);
    }

    private User saveUser(String username, String fullName, String phone) {
        long now = System.currentTimeMillis();
        User user = new User();
        user.setUsername(username);
        user.setFullName(fullName);
        user.setPersonnelCode("PC-" + username);
        user.setPhoneNumber(phone);
        user.setPasswordHash(passwordEncoder.encode("not-used"));
        user.setActive(true);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return userRepository.save(user);
    }

    // ------------------------------------------------ V84: the repeated breach, and who is named

    @Test
    void aBreachOfAnOpenAlarmIsPostedAgainOncePerReading() throws Exception {
        rule("DANGER");
        round(1, 120);
        dispatcher.drain();
        Long second = round(2, 130);
        dispatcher.drain();

        assertThat(RECEIVED).extracting(Received::eventType).containsExactly("ALARM_RAISED", "ALARM_REPEATED");
        JsonNode repeated = JSON.readTree(RECEIVED.get(1).body());
        assertThat(repeated.at("/alarm/id").asLong()).isEqualTo(liveAlarm().getId());
        assertThat(repeated.at("/alarm/occurrenceCount").asInt()).isEqualTo(2);
        assertThat(repeated.at("/alarm/lastValue").asText()).isEqualTo("130");
        assertThat(repeated.at("/logSheet/id").asLong()).isEqualTo(second);
        assertThat(repeated.get("readings")).hasSize(2);
        assertThat(RECEIVED.get(0).eventId()).isNotEqualTo(RECEIVED.get(1).eventId());

        // The same round judged again is the same reading: nothing is sent for it.
        alarmQueue.request(second, "COMPLETED");
        processor.drain();
        dispatcher.drain();
        assertThat(RECEIVED).hasSize(2);
    }

    @Test
    void aBreachAfterTheAlarmReturnedToNormalIsPostedAndANormalReadingIsNot() {
        rule("DANGER");
        round(1, 120);
        round(2, 50);
        assertThat(eventTypes()).containsExactly("ALARM_RAISED");
        round(3, 125);
        assertThat(eventTypes()).containsExactly("ALARM_RAISED", "ALARM_REPEATED");
    }

    @Test
    void aLateBreachOlderThanTheReadingThatClearedTheAlarmIsRecordedAndNotPosted() {
        rule("DANGER");
        round(1, 120);
        round(3, 50);
        round(2, 125);
        assertThat(liveAlarm().getOccurrenceCount()).as("it counts").isEqualTo(2);
        assertThat(eventTypes()).as("and says nothing about the machine now").containsExactly("ALARM_RAISED");
    }

    @Test
    void anEscalationIsNotPostedASecondTimeAsARepeatAndAReceiverMayLeaveRepeatsOut() {
        rule("WARNING");
        round(1, 85);
        round(2, 120);
        assertThat(eventTypes()).containsExactly("ALARM_RAISED", "ALARM_ESCALATED");
        jdbc.update("UPDATE alarm_webhook_endpoints SET event_types = 'ALARM_RAISED,ALARM_ESCALATED' WHERE id = ?", endpointId);
        round(3, 121);
        assertThat(eventTypes()).containsExactly("ALARM_RAISED", "ALARM_ESCALATED");
        jdbc.update("UPDATE alarm_webhook_endpoints SET event_types = 'ALARM_REPEATED' WHERE id = ?", endpointId);
        round(4, 122);
        assertThat(eventTypes()).containsExactly("ALARM_RAISED", "ALARM_ESCALATED", "ALARM_REPEATED");
    }

    @Test
    void everyMainSupervisorIsNamedAndOfTheOthersOnlyThoseOnTheCompletersShift() throws Exception {
        User secondMain = supervisorOnShift("main2", "C", true, unit);
        User sameShift = supervisorOnShift("same", "شیفت ۱", false, unit);
        supervisorOnShift("other", "شیفت ۲", false, unit);
        supervisorOnShift("blank", "  ", false, unit);
        supervisorOnShift("none", null, false, unit);
        User left = supervisorOnShift("left", "شیفت ۱", false, unit);
        jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", left.getId());
        User parentSameShift = supervisorOnShift("psame", "شیفت ۱", false, parentUnit);
        supervisorOnShift("pother", "شیفت ۲", false, parentUnit);
        // Typed on another keyboard: Arabic yeh, a Latin digit, a trailing space.
        completedBy = userOnShift("operator", "شيفت 1 ").getId();

        rule("DANGER");
        round(1, 120);
        JsonNode body = JSON.readTree(onlyDelivery(liveAlarm()).getPayload());

        JsonNode responsible = unitWithRelation(body.get("operationalUnits"), "RESPONSIBLE").get("supervisors");
        assertThat(responsible).extracting(s -> s.get("username").asText())
                .containsExactlyInAnyOrder(supervisor.getUsername(), secondMain.getUsername(), sameShift.getUsername());
        assertThat(responsible).filteredOn(s -> s.get("primary").asBoolean())
                .extracting(s -> s.get("username").asText())
                .containsExactlyInAnyOrder(supervisor.getUsername(), secondMain.getUsername());
        assertThat(unitWithRelation(body.get("operationalUnits"), "PARENT_OF_RESPONSIBLE").get("supervisors"))
                .extracting(s -> s.get("username").asText())
                .containsExactlyInAnyOrder(parentSupervisor.getUsername(), parentSameShift.getUsername());
    }

    @Test
    void theShiftOfTheRoundThatRepeatedTheBreachDecidesForTheRepeat() throws Exception {
        User a = supervisorOnShift("a", "A", false, unit);
        User b = supervisorOnShift("b", "B", false, unit);
        jdbc.update("UPDATE unit_supervisors SET is_primary = FALSE WHERE unit_id = ?", unit);
        rule("DANGER");
        completedBy = userOnShift("opa", "A").getId();
        round(1, 120);
        completedBy = userOnShift("opb", "B").getId();
        round(2, 125);

        List<AlarmWebhookDelivery> rows = deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId());
        assertThat(rows).hasSize(2);
        assertThat(responsibleNames(rows.get(0))).containsExactly(a.getUsername());
        assertThat(responsibleNames(rows.get(1))).containsExactly(b.getUsername());
    }

    @Test
    void withNoShiftOnTheCompleterOnlyMainSupervisorsAreNamedAndWithNoneTheListIsEmpty() throws Exception {
        supervisorOnShift("a", "A", false, unit);
        supervisorOnShift("none", null, false, unit);
        completedBy = userOnShift("op", null).getId();
        rule("DANGER");
        round(1, 120);
        assertThat(responsibleNames(onlyDelivery(liveAlarm()))).containsExactly(supervisor.getUsername());

        jdbc.update("UPDATE unit_supervisors SET is_primary = FALSE WHERE unit_id = ?", unit);
        round(2, 125);
        var rows = deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId());
        assertThat(responsibleNames(rows.getLast())).as("nobody is put there to fill the gap").isEmpty();
    }

    @Test
    void theReceiversPagePagesItsDeliveries() throws Exception {
        long now = System.currentTimeMillis();
        for (int i = 0; i < 60; i++) {
            jdbc.update("INSERT INTO alarm_webhook_deliveries (event_id, event_type, payload, state, next_attempt_at, "
                    + "created_at, endpoint_id, endpoint_name) VALUES (?, 'WEBHOOK_TEST', '{}', 'DELIVERED', ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), now, now, endpointId, String.format("row-%02d-%s", i, suffix));
        }
        String first = webhooksPage(null, null);
        assertThat(first).contains("row-59-" + suffix, "row-35-" + suffix).doesNotContain("row-34-" + suffix)
                .contains("/alarm-webhooks?page=1&amp;size=25#deliveries").contains("id=\"deliveries\"");
        String second = webhooksPage("1", null);
        assertThat(second).contains("row-34-" + suffix, "row-10-" + suffix).doesNotContain("row-35-" + suffix);
        assertThat(webhooksPage("0", "50")).contains("row-10-" + suffix).doesNotContain("row-09-" + suffix);
        // A page past the end, and sizes nobody offers, still answer.
        assertThat(webhooksPage("9999", null)).contains("این صفحه موردی ندارد").doesNotContain("هنوز ارسالی نبوده است");
        assertThat(webhooksPage("-3", "-1")).contains("row-59-" + suffix);
    }

    private String webhooksPage(String page, String size) throws Exception {
        var principal = new com.hnp.backendofflinefirst.security.AppUserDetails(supervisor, java.util.Set.of("ADMIN"),
                java.util.Set.of("GET:/alarm-webhooks", com.hnp.backendofflinefirst.security.Capabilities.SCOPE_PLANT_WIDE));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/alarm-webhooks")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(principal));
        if (page != null) {
            request.param("page", page);
        }
        if (size != null) {
            request.param("size", size);
        }
        return mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private List<String> eventTypes() {
        return deliveryRepository.findByAlarmIdOrderByIdAsc(liveAlarm().getId()).stream()
                .map(AlarmWebhookDelivery::getEventType).toList();
    }

    private static List<String> responsibleNames(AlarmWebhookDelivery delivery) throws Exception {
        List<String> names = new ArrayList<>();
        unitWithRelation(JSON.readTree(delivery.getPayload()).get("operationalUnits"), "RESPONSIBLE")
                .get("supervisors").forEach(s -> names.add(s.get("username").asText()));
        return names;
    }

    private User userOnShift(String name, String shift) {
        User user = saveUser("wh-" + name + "-" + suffix, name, "0912" + String.format("%07d", 7_000_000 + extraUsers.size()));
        user.setShift(shift);
        user = userRepository.save(user);
        extraUsers.add(user);
        return user;
    }

    private User supervisorOnShift(String name, String shift, boolean main, Long unitId) {
        User user = userOnShift(name, shift);
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id, is_primary) VALUES (?, ?, ?)", unitId, user.getId(), main);
        return user;
    }

    // ------------------------------------------------------------------ V70: attempts and the list

    @Test
    void theAttemptsSetInThePanelOverrideTheInstallationDefault() {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        nextStatus = 500;
        try {
            appSettingsService.saveAlarmWebhookMaxAttempts(1);
            assertThat(dispatcher.maxAttempts()).isEqualTo(1);
            dispatcher.drain();
            AlarmWebhookDelivery gaveUp = deliveryRepository.findById(id).orElseThrow();
            assertThat(gaveUp.getState()).as("one attempt in the panel, two in the property").isEqualTo(AlarmWebhookState.FAILED);
            assertThat(gaveUp.getAttempts()).isEqualTo(1);

            // Cleared, the property (2 in this context) decides again.
            appSettingsService.saveAlarmWebhookMaxAttempts(null);
            assertThat(dispatcher.maxAttempts()).isEqualTo(2);
            assertThat(appSettingsService.getAlarmWebhookMaxAttemptsOrNull()).isNull();
        } finally {
            appSettingsService.saveAlarmWebhookMaxAttempts(null);
        }
    }

    @Test
    void anAttemptCountOutsideOneToFiftyIsRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> appSettingsService.saveAlarmWebhookMaxAttempts(0))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> appSettingsService.saveAlarmWebhookMaxAttempts(51))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(appSettingsService.getAlarmWebhookMaxAttemptsOrNull()).isNull();
    }

    @Test
    void retryingAllFailedResendsOnlyTheFailedOfThatReceiver() {
        var other = endpoint("دیگر", "/other", null, null, false, true);
        rule("DANGER");
        round(1, 120);
        Alarm alarm = liveAlarm();
        List<AlarmWebhookDelivery> rows = deliveryRepository.findByAlarmIdOrderByIdAsc(alarm.getId());
        assertThat(rows).hasSize(2);
        Long mine = rows.stream().filter(r -> r.getEndpointId().equals(endpointId)).findFirst().orElseThrow().getId();
        Long theirs = rows.stream().filter(r -> r.getEndpointId().equals(other.endpoint().getId())).findFirst().orElseThrow().getId();
        jdbc.update("UPDATE alarm_webhook_deliveries SET state = 'FAILED', attempts = 2 WHERE id IN (?, ?)", mine, theirs);

        assertThat(dispatcher.retryFailed(endpointId)).isEqualTo(1);
        AlarmWebhookDelivery requeued = deliveryRepository.findById(mine).orElseThrow();
        assertThat(requeued.getState()).isEqualTo(AlarmWebhookState.PENDING);
        assertThat(requeued.getAttempts()).isZero();
        assertThat(deliveryRepository.findById(theirs).orElseThrow().getState()).isEqualTo(AlarmWebhookState.FAILED);

        // A second press finds nothing of that receiver; one without a receiver takes the rest.
        assertThat(dispatcher.retryFailed(endpointId)).isZero();
        assertThat(dispatcher.retryFailed(null)).isEqualTo(1);
        dispatcher.drain();
        assertThat(deliveryRepository.findById(mine).orElseThrow().getState()).isEqualTo(AlarmWebhookState.DELIVERED);
        assertThat(deliveryRepository.findById(theirs).orElseThrow().getState()).isEqualTo(AlarmWebhookState.DELIVERED);
    }

    @Test
    void theDeliveryListFiltersByStateAndReceiverAndResendsFromItself() throws Exception {
        rule("DANGER");
        round(1, 120);
        Long id = onlyDelivery(liveAlarm()).getId();
        jdbc.update("UPDATE alarm_webhook_deliveries SET state = 'FAILED', attempts = 2, last_error = 'HTTP 503' WHERE id = ?", id);

        var principal = new com.hnp.backendofflinefirst.security.AppUserDetails(supervisor, java.util.Set.of("ADMIN"),
                java.util.Set.of("GET:/alarm-webhooks", "POST:/alarm-deliveries/{id}/retry", "GET:/alarms",
                        com.hnp.backendofflinefirst.security.Capabilities.SCOPE_PLANT_WIDE));
        var auth = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(principal);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
        var get = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/alarm-deliveries");
        var ok = org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk();

        String failed = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/alarm-deliveries")
                        .param("state", "FAILED").param("endpointId", String.valueOf(endpointId)).with(auth))
                .andExpect(ok).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(failed).contains("data-delivery-state=\"FAILED\"")
                .contains("/alarm-deliveries/" + id + "/retry")
                .contains("name=\"from\" value=\"deliveries\"")
                .contains("data-retry-all-failed")
                // The bulk resend asks first: asset-status-decision.js does nothing without the
                // shared dialog on the page, and the form would submit with no question asked.
                .contains("id=\"statusDecisionModal\"")
                .contains("<dt>گیرنده</dt>")
                .contains("data-request-status=\"1 ارسال\"")
                .contains("HTTP 503")
                .doesNotContain(KEY).doesNotContain(signingSecret);
        String delivered = mvc.perform(get.param("state", "DELIVERED").param("endpointId", String.valueOf(endpointId)).with(auth))
                .andExpect(ok).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(delivered).doesNotContain("data-delivery-state=\"FAILED\"");

        // The file carries the same filters.
        var file = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/alarm-deliveries/export")
                        .param("state", "FAILED").param("endpointId", String.valueOf(endpointId)).with(auth))
                .andExpect(ok).andReturn().getResponse();
        assertThat(file.getContentType()).contains("spreadsheetml");

        // The single resend returns to the list.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/alarm-deliveries/" + id + "/retry")
                        .param("from", "deliveries").with(auth)
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/alarm-deliveries"));
        assertThat(deliveryRepository.findById(id).orElseThrow().getState()).isEqualTo(AlarmWebhookState.PENDING);
    }
}
