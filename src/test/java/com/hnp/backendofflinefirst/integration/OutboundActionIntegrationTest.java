package com.hnp.backendofflinefirst.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedEventType;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedPriority;
import com.hnp.backendofflinefirst.domain.MaintenanceNeedState;
import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.domain.OutboundAuthKind;
import com.hnp.backendofflinefirst.domain.OutboundBodyShape;
import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeed;
import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeedEvent;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.Location;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedEventRepository;
import com.hnp.backendofflinefirst.repository.AssetMaintenanceNeedRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.OutboundRequestRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.service.ApiKeyService;
import com.hnp.backendofflinefirst.service.AssetHierarchyService;
import com.hnp.backendofflinefirst.service.OperationalUnitService;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import com.hnp.backendofflinefirst.service.outbound.OutboundBodies;
import com.hnp.backendofflinefirst.service.outbound.OutboundDelivery;
import com.hnp.backendofflinefirst.service.outbound.OutboundRequestService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.AnswerMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyMapping;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.BodyRow;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.ConstantType;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Question;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.QuestionKind;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorAs;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorCount;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorOptions;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.SupervisorUnits;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.WhenEmpty;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionService;
import com.hnp.backendofflinefirst.service.outbound.OutboundCatalogue;
import com.hnp.backendofflinefirst.service.outbound.OutboundTargetService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * A maintenance need's request to another system (V71), end to end against a real HTTP receiver
 * on loopback: what is sent (both bodies, the credential and fixed headers, the signature), what
 * the answer does to the request, and that nothing ever moves the need.
 *
 * <p>Not {@code @Transactional}: the delivery reads and writes in its own transactions, which
 * would not see rows a test transaction never committed. Every row is removed after each test.
 */
@WithAppUser(roles = "ADMIN", authorities = {
        "GET:/maintenance-needs", "POST:/maintenance-needs/{id}/transition",
        "POST:/maintenance-needs/{id}/actions/{actionId}", "GET:/outbound-actions", "POST:/outbound-actions",
        "POST:/outbound-requests/{id}/retry", Capabilities.SCOPE_PLANT_WIDE, Capabilities.SUPERVISE_ANY_UNIT
})
class OutboundActionIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "tok-cmms-123";

    private record Received(String path, Map<String, List<String>> headers, String body) {
        String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().getFirst()).findFirst().orElse(null);
        }
    }

    private record Answer(int status, String body, Map<String, String> headers) {}

    private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    private static final ConcurrentLinkedQueue<Answer> ANSWERS = new ConcurrentLinkedQueue<>();
    /** The system a target is moved to: another port, so another server. */
    private static final List<Received> ELSEWHERE = new CopyOnWriteArrayList<>();
    /** Run once while a POST is being answered: what another worker does in the meantime. */
    private static final java.util.concurrent.atomic.AtomicReference<Runnable> MEANWHILE = new java.util.concurrent.atomic.AtomicReference<>();
    private static final HttpServer SERVER = serve(RECEIVED);
    private static final HttpServer OTHER_SERVER = serve(ELSEWHERE);

    private static HttpServer serve(List<Received> into) {
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", exchange -> {
            try {
                if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                byte[] body = exchange.getRequestBody().readAllBytes();
                into.add(new Received(exchange.getRequestURI().getPath(),
                        Map.copyOf(exchange.getRequestHeaders()), new String(body, StandardCharsets.UTF_8)));
                Answer answer = ANSWERS.poll();
                Runnable meanwhile = MEANWHILE.getAndSet(null);
                if (meanwhile != null) {
                    meanwhile.run();
                }
                if (answer == null) {
                    answer = new Answer(200, "{}", Map.of());
                }
                answer.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                byte[] out = answer.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(answer.status(), out.length == 0 ? -1 : out.length);
                if (out.length > 0) {
                    try (OutputStream stream = exchange.getResponseBody()) {
                        stream.write(out);
                    }
                }
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return server;
    }

    @DynamicPropertySource
    static void receiver(DynamicPropertyRegistry registry) {
        registry.add("app.alarm.webhook.allowed-hosts", () -> "127.0.0.1");
        registry.add("app.alarm.webhook.max-attempts", () -> "2");
        registry.add("app.alarm.webhook.request-timeout-ms", () -> "2000");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired OperationalUnitRepository unitRepository;
    @Autowired OperationalUnitService unitService;
    @Autowired UserRepository userRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired AssetHierarchyService hierarchyService;
    @Autowired AssetClassRepository classRepository;
    @Autowired FieldDefinitionRepository fieldRepository;
    @Autowired AssetEntryRepository assetRepository;
    @Autowired AssetMaintenanceNeedRepository needRepository;
    @Autowired AssetMaintenanceNeedEventRepository eventRepository;
    @Autowired OutboundRequestRepository requestRepository;
    @Autowired OutboundTargetService targetService;
    @Autowired OutboundActionService actionService;
    @Autowired OutboundRequestService requestService;
    @Autowired OutboundDelivery delivery;
    @Autowired ApiKeyService apiKeyService;
    @Autowired WebApplicationContext context;

    private String suffix;
    private Long parentUnitId;
    private Long unitId;
    private User requester;
    private User supervisorLow;
    private User supervisorPrimary;
    private User parentSupervisor;
    private Long locationId;
    private Long subFunctionId;
    private Long classId;
    private Long fieldId;
    private AssetEntry asset;
    private Long ruleId;
    private Long alarmId;
    private AssetMaintenanceNeed need;
    private Long targetId;
    private String signingSecret;
    private final List<Long> apiKeyIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        RECEIVED.clear();
        ELSEWHERE.clear();
        ANSWERS.clear();
        MEANWHILE.set(null);
        seed();
        var target = targetService.create(new OutboundTargetService.Form("CMMS " + suffix, url("/cmms"), true,
                OutboundAuthKind.BEARER, null, null, TOKEN, List.of(
                        new OutboundTargetService.HeaderForm("X-Tenant", "plant-1", false),
                        new OutboundTargetService.HeaderForm("X-Client-Secret", "s3cr3t-value", true))), requester.getId());
        targetId = target.target().getId();
        signingSecret = target.signingSecret();
    }

    @AfterEach
    void tearDown() {
        delivery.drain();
        if (need == null || targetId == null) {
            return; // The seed itself failed; its own exception is the report.
        }
        jdbc.update("DELETE FROM outbound_actions WHERE target_id = ?", targetId);
        jdbc.update("DELETE FROM outbound_requests WHERE need_id = ?", need.getId());
        jdbc.update("DELETE FROM outbound_targets WHERE name LIKE ?", "%" + suffix);
        jdbc.update("DELETE FROM asset_maintenance_needs WHERE asset_id = ?", asset.getId());
        jdbc.update("DELETE FROM alarms WHERE id = ?", alarmId);
        jdbc.update("DELETE FROM alarm_rules WHERE id = ?", ruleId);
        jdbc.update("DELETE FROM asset_conditions WHERE asset_id = ?", asset.getId());
        jdbc.update("DELETE FROM asset_entries WHERE id = ?", asset.getId());
        jdbc.update("DELETE FROM field_definitions WHERE id = ?", fieldId);
        jdbc.update("DELETE FROM asset_classes WHERE id = ?", classId);
        jdbc.update("DELETE FROM sub_functions WHERE id = ?", subFunctionId);
        jdbc.update("DELETE FROM locations WHERE id = ?", locationId);
        for (Long keyId : apiKeyIds) {
            jdbc.update("DELETE FROM api_key_usage WHERE api_key_id = ?", keyId);
            jdbc.update("DELETE FROM api_key_forms WHERE api_key_id = ?", keyId);
            jdbc.update("DELETE FROM api_key_categories WHERE api_key_id = ?", keyId);
            jdbc.update("DELETE FROM api_keys WHERE id = ?", keyId);
        }
        for (User u : List.of(requester, supervisorLow, supervisorPrimary, parentSupervisor)) {
            jdbc.update("DELETE FROM unit_supervisors WHERE user_id = ?", u.getId());
            jdbc.update("DELETE FROM users WHERE id = ?", u.getId());
        }
        jdbc.update("DELETE FROM operational_units WHERE id = ?", unitId);
        jdbc.update("DELETE FROM operational_units WHERE id = ?", parentUnitId);
    }

    // ================================================================== the two receivers the user described

    @Test
    @DisplayName("a minimal target: asset code, a fixed asset kind, type and class, a description, the requester and the first supervisor")
    void aMinimalMappedBodyCarriesOnlyWhatTheTargetAskedFor() throws Exception {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.MAPPED, true, Filters.none(),
                List.of(new Question("desc", "شرح کار", QuestionKind.LONG_TEXT, true, List.of(),
                        OutboundActionDefinition.Prefill.NEED_DESCRIPTION)),
                new BodyMapping(List.of(
                        field("WorkOrder.AssetCode", "asset.code", true),
                        constant("WorkOrder.AssetKind", ConstantType.TEXT, "ASSET"),
                        constant("WorkOrder.Type", ConstantType.TEXT, "CM"),
                        constant("WorkOrder.Class", ConstantType.TEXT, "MECH"),
                        field("WorkOrder.Description", "answers.desc", true),
                        field("WorkOrder.ReportedBy", "requestedBy.personnelCode", true),
                        new BodyRow("WorkOrder.Supervisor", "unit.supervisors", null, null, null, null, WhenEmpty.OMIT,
                                true, new SupervisorOptions(SupervisorUnits.OWN, SupervisorCount.FIRST, SupervisorAs.CODES))),
                        null),
                new AnswerMapping("/result/woNumber", "/result/link", "/result/message", null, null, null));
        ANSWERS.add(new Answer(201, "{\"result\":{\"woNumber\":\"WO-77\",\"link\":\"http://127.0.0.1/wo/77\",\"message\":\"ثبت شد\"}}", Map.of()));

        OutboundRequest request = press(need.getId(), action.getId(), Map.of("desc", "تعویض بیرینگ سمت کوپلینگ"),
                requester.getId());
        assertThat(request.getState()).isEqualTo(OutboundRequestState.QUEUED);
        delivery.drain();

        assertThat(RECEIVED).hasSize(1);
        Received received = RECEIVED.getFirst();
        JsonNode body = JSON.readTree(received.body());
        // Exactly the keys asked for, nothing else: the first system ignores nothing because it gets nothing extra.
        assertThat(body.fieldNames()).toIterable().containsExactly("WorkOrder");
        JsonNode wo = body.get("WorkOrder");
        assertThat(wo.fieldNames()).toIterable().containsExactly(
                "AssetCode", "AssetKind", "Type", "Class", "Description", "ReportedBy", "Supervisor");
        assertThat(wo.get("AssetCode").asText()).isEqualTo(asset.getAssetCode());
        assertThat(wo.get("AssetKind").asText()).isEqualTo("ASSET");
        assertThat(wo.get("Type").asText()).isEqualTo("CM");
        assertThat(wo.get("Class").asText()).isEqualTo("MECH");
        assertThat(wo.get("Description").asText()).isEqualTo("تعویض بیرینگ سمت کوپلینگ");
        assertThat(wo.get("ReportedBy").asText()).isEqualTo(requester.getPersonnelCode());
        // «The first» is the unit's primary supervisor, not the lowest code.
        assertThat(wo.get("Supervisor").asText()).isEqualTo(supervisorPrimary.getPersonnelCode());

        // The credential, the fixed headers (the secret one decrypted), the event headers and the signature.
        assertThat(received.header("Authorization")).isEqualTo("Bearer " + TOKEN);
        assertThat(received.header("X-Tenant")).isEqualTo("plant-1");
        assertThat(received.header("X-Client-Secret")).isEqualTo("s3cr3t-value");
        assertThat(received.header("X-Event-Type")).isEqualTo("need.action.requested.v1");
        assertThat(received.header("X-Event-Id")).isEqualTo(request.getId().toString());
        String timestamp = received.header("X-Webhook-Timestamp");
        assertThat(received.header("X-Webhook-Signature")).isEqualTo("sha256=" + SignedWebhookPost.signature(
                signingSecret, timestamp, received.body().getBytes(StandardCharsets.UTF_8)));

        OutboundRequest done = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(done.getState()).isEqualTo(OutboundRequestState.ACCEPTED);
        assertThat(done.getExternalId()).isEqualTo("WO-77");
        assertThat(done.getExternalMessage()).isEqualTo("ثبت شد");
        assertThat(done.getMappingVersion()).isEqualTo(1);
        // Nothing that came back moved the need; the timeline says what happened.
        assertThat(needRepository.findById(need.getId()).orElseThrow().getState()).isEqualTo(MaintenanceNeedState.OPEN);
        assertThat(eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(AssetMaintenanceNeedEvent::getEventType)
                .contains(MaintenanceNeedEventType.ACTION_REQUESTED, MaintenanceNeedEventType.ACTION_ACCEPTED);
    }

    @Test
    @DisplayName("a target that wants more gets the standard envelope: asset, hierarchy, unit and supervisors, the source alarm and the answers")
    void theStandardEnvelopeCarriesTheWholePicture() throws Exception {
        OutboundAction action = action("درخواست کالا", OutboundBodyShape.STANDARD, false, Filters.none(),
                List.of(new Question("qty", "تعداد", QuestionKind.SHORT_TEXT, true, List.of(), null)), null,
                AnswerMapping.defaults());
        press(need.getId(), action.getId(), Map.of("qty", "2"), requester.getId());
        delivery.drain();

        JsonNode root = JSON.readTree(RECEIVED.getFirst().body());
        assertThat(root.get("type").asText()).isEqualTo("need.action.requested.v1");
        assertThat(root.get("specversion").asText()).isEqualTo("1.0");
        JsonNode data = root.get("data");
        assertThat(data.at("/action/label").asText()).isEqualTo("درخواست کالا " + suffix);
        assertThat(data.at("/asset/code").asText()).isEqualTo(asset.getAssetCode());
        assertThat(data.at("/asset/subFunctionCode").asText()).isEqualTo("OSF-" + suffix);
        assertThat(data.at("/asset/locationCode").asText()).isEqualTo("OLOC-" + suffix);
        assertThat(data.at("/asset/className").asText()).isEqualTo("پمپ " + suffix);
        assertThat(data.at("/need/id").asLong()).isEqualTo(need.getId());
        assertThat(data.at("/need/type/code").asText()).isEqualTo("BEARING");
        assertThat(data.at("/need/unit/code").asText()).isEqualTo("OU-" + suffix);
        JsonNode supervisors = data.at("/need/unit/supervisors");
        assertThat(supervisors).hasSize(2);
        assertThat(supervisors.get(0).get("personnelCode").asText()).isEqualTo(supervisorPrimary.getPersonnelCode());
        assertThat(supervisors.get(0).get("primary").asBoolean()).isTrue();
        assertThat(data.at("/source/kind").asText()).isEqualTo("ALARM");
        assertThat(data.at("/source/alarmId").asLong()).isEqualTo(alarmId);
        assertThat(data.at("/source/parameter/key").asText()).isEqualTo("temp");
        assertThat(data.at("/requestedBy/personnelCode").asText()).isEqualTo(requester.getPersonnelCode());
        assertThat(data.at("/answers/qty").asText()).isEqualTo("2");
        // No person's name in the standard envelope.
        assertThat(RECEIVED.getFirst().body()).doesNotContain(requester.getFullName());
        // A 2xx without a number is SENT.
        assertThat(requestsOfNeed(need.getId()).getFirst().getState())
                .isEqualTo(OutboundRequestState.SENT);
    }

    @Test
    @DisplayName("BOTH (V72): the standard envelope exactly as STANDARD sends it, with the mapped keys beside it at the top level")
    void bothSendsTheEnvelopeAndTheMappedKeysTogether() throws Exception {
        OutboundAction action = action("هر دو", OutboundBodyShape.BOTH, false, Filters.none(),
                List.of(new Question("qty", "تعداد", QuestionKind.SHORT_TEXT, true, List.of(), null)),
                new BodyMapping(List.of(
                        field("WorkOrder.AssetCode", "asset.code", true),
                        constant("WorkOrder.Type", ConstantType.TEXT, "CM"),
                        field("WorkOrder.Qty", "answers.qty", true)), null),
                AnswerMapping.defaults());
        OutboundRequest request = press(need.getId(), action.getId(), Map.of("qty", "4"), requester.getId());
        assertThat(request.getBodyShape()).isEqualTo(OutboundBodyShape.BOTH);
        delivery.drain();

        JsonNode root = JSON.readTree(RECEIVED.getFirst().body());
        // The envelope's keys first and unchanged, then the target's own key.
        assertThat(root.fieldNames()).toIterable().containsExactly(
                "specversion", "id", "type", "source", "time", "subject", "data", "WorkOrder");
        assertThat(root.get("type").asText()).isEqualTo("need.action.requested.v1");
        assertThat(root.get("id").asText()).isEqualTo(request.getId().toString());
        assertThat(root.at("/data/asset/code").asText()).isEqualTo(asset.getAssetCode());
        assertThat(root.at("/data/answers/qty").asText()).isEqualTo("4");
        assertThat(root.at("/WorkOrder/AssetCode").asText()).isEqualTo(asset.getAssetCode());
        assertThat(root.at("/WorkOrder/Type").asText()).isEqualTo("CM");
        assertThat(root.at("/WorkOrder/Qty").asText()).isEqualTo("4");
        // The envelope part is byte-for-byte what a STANDARD button builds from the same facts.
        ObjectNode envelopeOnly = ((ObjectNode) root.deepCopy());
        envelopeOnly.remove("WorkOrder");
        assertThat(envelopeOnly.fieldNames()).toIterable().containsExactlyElementsOf(OutboundBodies.STANDARD_TOP_KEYS);

        // A mapped path that starts with an envelope key is refused at save — it would rewrite our contract.
        assertThatThrownBy(() -> action("هر دو نادرست", OutboundBodyShape.BOTH, false, Filters.none(), List.of(),
                new BodyMapping(List.of(constant("data.extra", ConstantType.TEXT, "x")), null), AnswerMapping.defaults()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("data.extra");
        assertThatThrownBy(() -> action("هر دو نادرست", OutboundBodyShape.BOTH, false, Filters.none(), List.of(),
                new BodyMapping(List.of(constant("id", ConstantType.TEXT, "x")), null), AnswerMapping.defaults()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("«id»");
        // A key for nesting the envelope means nothing here — the envelope is already at the top — so it is dropped.
        OutboundAction nested = action("هر دو با کلید", OutboundBodyShape.BOTH, false, Filters.none(), List.of(),
                new BodyMapping(List.of(constant("X.Y", ConstantType.TEXT, "z")), "logsheetEvent"), AnswerMapping.defaults());
        assertThat(BodyMapping.parse(nested.getBodyMapping()).standardAt()).isNull();
        // Without a row BOTH is just STANDARD, and is refused as a mapping without rows.
        assertThatThrownBy(() -> action("هر دو خالی", OutboundBodyShape.BOTH, false, Filters.none(), List.of(),
                null, AnswerMapping.defaults())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("the envelope's top-level keys are exactly the list a BOTH body protects")
    void theProtectedKeysAreTheEnvelopesKeys() throws Exception {
        OutboundAction action = action("کلیدها", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        press(need.getId(), action.getId(), Map.of(), requester.getId());
        delivery.drain();
        assertThat(JSON.readTree(RECEIVED.getFirst().body()).fieldNames()).toIterable()
                .containsExactlyElementsOf(OutboundBodies.STANDARD_TOP_KEYS);
    }

    // ================================================================== refusals at the press

    @Test
    @DisplayName("an exclusive button refuses a second press while one is open, and allows it again once the first is rejected")
    void oneOpenRequestPerNeedForAnExclusiveButton() throws Exception {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.STANDARD, true, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        OutboundRequest first = press(need.getId(), action.getId(), Map.of(), requester.getId());
        assertThatThrownBy(() -> press(need.getId(), action.getId(), Map.of(), requester.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(OutboundRequestService.shortId(first.getId()));

        ANSWERS.add(new Answer(422, "{\"message\":\"کد تجهیز در سامانه نیست\"}", Map.of()));
        delivery.drain();
        OutboundRequest rejected = requestRepository.findById(first.getId()).orElseThrow();
        assertThat(rejected.getState()).isEqualTo(OutboundRequestState.REJECTED);
        assertThat(rejected.getExternalMessage()).isEqualTo("کد تجهیز در سامانه نیست");
        assertThat(rejected.getAttempts()).isEqualTo(1);

        // Rejected is not open: a new press is allowed — and a resend of the rejected one would be refused now.
        OutboundRequest second = press(need.getId(), action.getId(), Map.of(), requester.getId());
        assertThatThrownBy(() -> requestService.resend(first.getId(), requester.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(OutboundRequestService.shortId(second.getId()));
    }

    @Test
    @DisplayName("an empty required field, a closed need, a filter that does not match and an unknown choice all refuse the press and store nothing")
    void thePressIsRefusedWithAReason() {
        OutboundAction needsCriticality = action("با بحرانیت", OutboundBodyShape.MAPPED, false, Filters.none(), List.of(),
                new BodyMapping(List.of(field("Criticality", "asset.criticality", true)), null), AnswerMapping.defaults());
        assertThatThrownBy(() -> press(need.getId(), needsCriticality.getId(), Map.of(), requester.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("بحرانیت تجهیز");

        OutboundAction highOnly = action("فقط فوری", OutboundBodyShape.STANDARD, false,
                new Filters(List.of(), List.of(), List.of("HIGH"), List.of()), List.of(), null, AnswerMapping.defaults());
        assertThat(offered(need)).extracting(a -> a.action().getId()).doesNotContain(highOnly.getId());
        assertThatThrownBy(() -> press(need.getId(), highOnly.getId(), Map.of(), requester.getId()))
                .isInstanceOf(IllegalStateException.class);

        OutboundAction choice = action("با انتخاب", OutboundBodyShape.STANDARD, false, Filters.none(),
                List.of(new Question("kind", "نوع", QuestionKind.CHOICE, true, List.of("PM", "CM"), null)), null,
                AnswerMapping.defaults());
        assertThatThrownBy(() -> press(need.getId(), choice.getId(), Map.of("kind", "XX"), requester.getId()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> press(need.getId(), choice.getId(), Map.of(), requester.getId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("نوع");

        jdbc.update("UPDATE asset_maintenance_needs SET state = 'DONE', close_reason = 'DONE', close_note = 'x', closed_at = 1 WHERE id = ?",
                need.getId());
        assertThatThrownBy(() -> press(need.getId(), choice.getId(), Map.of("kind", "PM"), requester.getId()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("بسته");
        assertThat(requestsOfNeed(need.getId())).isEmpty();
    }

    // ================================================================== what the answer does

    @Test
    @DisplayName("a 503 is retried and then FAILED; a resend goes out with the same id and the same bytes")
    void aTargetThatIsDownFailsAfterTheAttemptsAndIsResentUnchanged() {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.STANDARD, true, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        OutboundRequest request = press(need.getId(), action.getId(), Map.of(), requester.getId());
        ANSWERS.add(new Answer(503, "", Map.of()));
        ANSWERS.add(new Answer(503, "", Map.of()));
        delivery.drain();
        assertThat(requestRepository.findById(request.getId()).orElseThrow().getState()).isEqualTo(OutboundRequestState.QUEUED);
        jdbc.update("UPDATE outbound_requests SET next_attempt_at = 0 WHERE id = ?", request.getId());
        delivery.drain();
        OutboundRequest failed = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(failed.getState()).isEqualTo(OutboundRequestState.FAILED);
        assertThat(failed.getAttempts()).isEqualTo(2);
        assertThat(failed.getLastStatusCode()).isEqualTo(503);

        assertThat(requestService.resendFailed(targetId, requester.getId())).isEqualTo(1);
        ANSWERS.add(new Answer(200, "{\"externalId\":\"REQ-9\"}", Map.of()));
        delivery.drain();
        assertThat(RECEIVED).hasSize(3);
        assertThat(RECEIVED.get(2).body()).isEqualTo(RECEIVED.get(0).body());
        assertThat(RECEIVED.get(2).header("X-Event-Id")).isEqualTo(request.getId().toString());
        OutboundRequest accepted = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(accepted.getState()).isEqualTo(OutboundRequestState.ACCEPTED);
        assertThat(accepted.getExternalId()).isEqualTo("REQ-9");
        assertThat(eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(AssetMaintenanceNeedEvent::getEventType)
                .containsSubsequence(MaintenanceNeedEventType.ACTION_REQUESTED, MaintenanceNeedEventType.ACTION_FAILED,
                        MaintenanceNeedEventType.ACTION_RESENT, MaintenanceNeedEventType.ACTION_ACCEPTED);
    }

    @Test
    @DisplayName("an answer belongs to its own attempt: a resend does not show the refusal beside the acceptance (R-89)")
    void aResendLeavesTheEarlierAnswerBehind() {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.STANDARD, true, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        OutboundRequest request = press(need.getId(), action.getId(), Map.of(), requester.getId());
        ANSWERS.add(new Answer(422, "{\"message\":\"کد تجهیز نیست\"}", Map.of()));
        delivery.drain();
        assertThat(requestRepository.findById(request.getId()).orElseThrow().getExternalMessage()).isEqualTo("کد تجهیز نیست");

        jdbc.update("UPDATE outbound_requests SET external_id = 'OLD-1', external_url = 'https://cmms.local/old' WHERE id = ?", request.getId());
        requestService.resend(request.getId(), requester.getId());
        OutboundRequest queued = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(queued).extracting(OutboundRequest::getExternalId, OutboundRequest::getExternalUrl, OutboundRequest::getExternalMessage,
                OutboundRequest::getLastStatusCode, OutboundRequest::getLastError).containsOnlyNulls();

        ANSWERS.add(new Answer(200, "", Map.of()));
        delivery.drain();
        OutboundRequest sent = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(sent.getState()).isEqualTo(OutboundRequestState.SENT);
        assertThat(sent.getExternalMessage()).isNull();
        assertThat(eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(AssetMaintenanceNeedEvent::getNote).anyMatch(note -> note.contains("کد تجهیز نیست"))
                .anyMatch(note -> note.contains("https://cmms.local/old"));
    }

    @Test
    @DisplayName("a failed request of a need closed since is not resent — neither from its page nor by «resend every failed»")
    void aClosedNeedSendsNothingOnAResend() {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.STANDARD, true, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        OutboundRequest request = press(need.getId(), action.getId(), Map.of(), requester.getId());
        jdbc.update("UPDATE outbound_requests SET state = 'FAILED' WHERE id = ?", request.getId());
        jdbc.update("UPDATE asset_maintenance_needs SET state = 'DONE', close_reason = 'DONE', close_note = 'x', closed_at = 1 WHERE id = ?",
                need.getId());

        assertThatThrownBy(() -> requestService.resend(request.getId(), requester.getId()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("بسته");
        assertThat(requestService.resendFailed(targetId, requester.getId())).isZero();

        delivery.drain();
        assertThat(RECEIVED).isEmpty();
        assertThat(requestRepository.findById(request.getId()).orElseThrow().getState())
                .isEqualTo(OutboundRequestState.FAILED);
        assertThat(eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(AssetMaintenanceNeedEvent::getEventType)
                .doesNotContain(MaintenanceNeedEventType.ACTION_RESENT);
    }

    @Test
    @DisplayName("a success condition that does not hold is REJECTED; a number may come from the Location header")
    void theSuccessConditionAndTheLocationHeader() {
        OutboundAction strict = action("شرط‌دار", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null,
                new AnswerMapping(null, null, "/error", "/ok", "true", null));
        OutboundRequest refused = press(need.getId(), strict.getId(), Map.of(), requester.getId());
        ANSWERS.add(new Answer(200, "{\"ok\":false,\"error\":\"unknown asset\"}", Map.of()));
        delivery.drain();
        OutboundRequest row = requestRepository.findById(refused.getId()).orElseThrow();
        assertThat(row.getState()).isEqualTo(OutboundRequestState.REJECTED);
        assertThat(row.getExternalMessage()).isEqualTo("unknown asset");

        OutboundAction located = action("از هدر", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null,
                new AnswerMapping(null, null, null, null, null, "Location"));
        OutboundRequest created = press(need.getId(), located.getId(), Map.of(), requester.getId());
        ANSWERS.add(new Answer(201, "", Map.of("Location", "/api/work-orders/WO-501?x=1")));
        delivery.drain();
        assertThat(requestRepository.findById(created.getId()).orElseThrow().getExternalId()).isEqualTo("WO-501");
    }

    // ================================================================== targets, secrets, preview

    @Test
    @DisplayName("a credential and a secret header are stored encrypted, never shown again, and refused when they could inject a header")
    void credentialsAreEncryptedAndChecked() {
        String stored = jdbc.queryForObject("SELECT auth_secret_enc FROM outbound_targets WHERE id = ?", String.class, targetId);
        assertThat(stored).startsWith("v1:").doesNotContain(TOKEN);
        String header = jdbc.queryForObject(
                "SELECT value_stored FROM outbound_target_headers WHERE target_id = ? AND name = 'X-Client-Secret'", String.class, targetId);
        assertThat(header).startsWith("v1:").doesNotContain("s3cr3t");

        // An edit with the secrets left blank keeps them.
        targetService.update(targetId, new OutboundTargetService.Form("CMMS " + suffix, url("/cmms"), true,
                OutboundAuthKind.BEARER, null, null, "", List.of(
                        new OutboundTargetService.HeaderForm("X-Tenant", "plant-2", false),
                        new OutboundTargetService.HeaderForm("X-Client-Secret", "", true))), requester.getId());
        assertThat(jdbc.queryForObject("SELECT auth_secret_enc FROM outbound_targets WHERE id = ?", String.class, targetId))
                .isEqualTo(stored);
        assertThat(jdbc.queryForObject("SELECT value_stored FROM outbound_target_headers WHERE target_id = ? AND name = 'X-Client-Secret'",
                String.class, targetId)).isEqualTo(header);

        assertThatThrownBy(() -> targetService.update(targetId, new OutboundTargetService.Form("CMMS " + suffix, url("/cmms"), true,
                OutboundAuthKind.BEARER, null, null, "", List.of(new OutboundTargetService.HeaderForm("Authorization", "x", false))),
                requester.getId())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> targetService.update(targetId, new OutboundTargetService.Form("CMMS " + suffix, url("/cmms"), true,
                OutboundAuthKind.BEARER, null, null, "", List.of(new OutboundTargetService.HeaderForm("X-Ok", "a\r\nX-Evil: 1", false))),
                requester.getId())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> targetService.create(new OutboundTargetService.Form("Other " + suffix, "http://169.254.169.254/x", true,
                OutboundAuthKind.NONE, null, null, null, List.of()), requester.getId()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("the preview builds the request on a real need, masks every secret and sends nothing")
    void thePreviewSendsNothing() {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.MAPPED, true, Filters.none(), List.of(),
                new BodyMapping(List.of(field("AssetCode", "asset.code", true)), null), AnswerMapping.defaults());
        var preview = actionService.preview(action.getId(), need.getId(), requester);
        assertThat(preview.body()).contains(asset.getAssetCode());
        assertThat(preview.headers().get("Authorization")).isEqualTo("Bearer ••••");
        assertThat(preview.headers().get("X-Client-Secret")).isEqualTo("••••");
        assertThat(preview.headers().get("X-Tenant")).isEqualTo("plant-1");
        assertThat(preview.headers().values()).noneMatch(v -> v.contains(TOKEN) || v.contains("s3cr3t"));
        delivery.drain();
        assertThat(RECEIVED).isEmpty();
        assertThat(requestsOfNeed(need.getId())).isEmpty();
    }

    @Test
    @WithAppUser(username = "ob-outsider", authorities = {"GET:/outbound-actions", "POST:/outbound-actions"})
    @DisplayName("the preview and the press read only a need the person may see")
    void aNeedOutsideTheViewersUnitsIsNeitherPreviewedNorPressed() {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        assertThatThrownBy(() -> actionService.preview(action.getId(), need.getId(), requester))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        // Without a need named, a sample is taken only from what the viewer sees — here nothing.
        assertThatThrownBy(() -> actionService.preview(action.getId(), null, requester))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> press(need.getId(), action.getId(), Map.of(), requester.getId()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(requestsOfNeed(need.getId())).isEmpty();
    }

    @Test
    @DisplayName("supervisors: own unit, with ancestors, or the nearest unit that has any — and a primary kept through a unit edit")
    void supervisorsFollowTheChosenRule() throws Exception {
        OutboundAction action = action("سرپرستان", OutboundBodyShape.MAPPED, false, Filters.none(), List.of(),
                new BodyMapping(List.of(
                        new BodyRow("own", "unit.supervisors", null, null, null, null, WhenEmpty.OMIT, false,
                                new SupervisorOptions(SupervisorUnits.OWN, SupervisorCount.ALL, SupervisorAs.CODES)),
                        new BodyRow("up", "unit.supervisors", null, null, null, null, WhenEmpty.OMIT, false,
                                new SupervisorOptions(SupervisorUnits.OWN_AND_ANCESTORS, SupervisorCount.ALL, SupervisorAs.OBJECTS))),
                        null), AnswerMapping.defaults());
        // An edit of the unit that does not post the primary keeps it.
        OperationalUnit form = unitRepository.findById(unitId).orElseThrow();
        unitService.update(unitId, form, List.of(supervisorLow.getId(), supervisorPrimary.getId()), List.of());
        assertThat(unitService.primarySupervisorIds(unitId)).containsExactly(supervisorPrimary.getId());

        press(need.getId(), action.getId(), Map.of(), requester.getId());
        delivery.drain();
        JsonNode body = JSON.readTree(RECEIVED.getFirst().body());
        assertThat(body.get("own")).extracting(JsonNode::asText)
                .containsExactly(supervisorPrimary.getPersonnelCode(), supervisorLow.getPersonnelCode());
        assertThat(body.get("up")).hasSize(3);
        assertThat(body.get("up").get(2).get("personnelCode").asText()).isEqualTo(parentSupervisor.getPersonnelCode());
        assertThat(body.get("up").get(2).get("level").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("«کد پرسنلی نخستین سرپرست واحد»: one code as text — the primary, else the lowest code — whatever the row's count and shape say")
    void theFirstSupervisorFieldSendsOneCode() throws Exception {
        // The row asks for «all, as objects»; the field pins «the first, as a code» and keeps only the units.
        OutboundAction action = action("نخستین سرپرست", OutboundBodyShape.MAPPED, false, Filters.none(), List.of(),
                new BodyMapping(List.of(new BodyRow("WorkOrder.Supervisor", OutboundCatalogue.FIRST_SUPERVISOR, null, null,
                        null, null, WhenEmpty.OMIT, true,
                        new SupervisorOptions(SupervisorUnits.OWN, SupervisorCount.ALL, SupervisorAs.OBJECTS))), null),
                AnswerMapping.defaults());
        BodyRow stored = BodyMapping.parse(action.getBodyMapping()).rows().getFirst();
        assertThat(stored.supervisors()).isEqualTo(
                new SupervisorOptions(SupervisorUnits.OWN, SupervisorCount.FIRST, SupervisorAs.CODES));

        press(need.getId(), action.getId(), Map.of(), requester.getId());
        delivery.drain();
        JsonNode supervisor = JSON.readTree(RECEIVED.getLast().body()).at("/WorkOrder/Supervisor");
        assertThat(supervisor.isTextual()).isTrue();
        assertThat(supervisor.asText()).isEqualTo(supervisorPrimary.getPersonnelCode());

        // With no «سرپرست اصلی» marked, the lowest personnel code — and the request's note says so.
        jdbc.update("UPDATE unit_supervisors SET is_primary = FALSE WHERE unit_id = ?", unitId);
        OutboundRequest second = press(need.getId(), action.getId(), Map.of(), requester.getId());
        delivery.drain();
        String lowest = java.util.stream.Stream.of(supervisorPrimary.getPersonnelCode(), supervisorLow.getPersonnelCode())
                .sorted().findFirst().orElseThrow();
        assertThat(JSON.readTree(RECEIVED.getLast().body()).at("/WorkOrder/Supervisor").asText()).isEqualTo(lowest);
        assertThat(second.getNote()).contains("سرپرست اصلی تعیین نشده");

        // The panel offers it in the row's value list.
        assertThat(OutboundCatalogue.labelOf(OutboundCatalogue.FIRST_SUPERVISOR)).startsWith("کد پرسنلی نخستین سرپرست واحد");
    }

    // ================================================================== a later answer (§66 phase 3)

    @Test
    @DisplayName("the target reports COMPLETED through the integration API with a key allowed to; nothing moves the need")
    void theTargetReportsTheStatusLater() throws Exception {
        OutboundAction action = action("صدور درخواست کار", OutboundBodyShape.STANDARD, true, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
        OutboundRequest request = press(need.getId(), action.getId(), Map.of(), requester.getId());
        delivery.drain();

        var allowed = apiKeyService.create("CMMS-status " + suffix, null, null, null);
        apiKeyIds.add(allowed.key().getId());
        apiKeyService.setNeedStatusWrite(allowed.key().getId(), true, requester.getId());
        var readOnly = apiKeyService.create("CMMS-read " + suffix, null, null, null);
        apiKeyIds.add(readOnly.key().getId());

        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String path = "/integration/v1/need-requests/" + request.getId() + "/status";
        String completed = "{\"state\":\"COMPLETED\",\"externalId\":\"WO-88\",\"message\":\"done in CMMS\"}";

        mvc.perform(post(path).header("X-API-Key", readOnly.apiKey()).contentType("application/json").content(completed))
                .andExpect(status().isForbidden());
        String answer = mvc.perform(post(path).header("X-API-Key", allowed.apiKey()).contentType("application/json").content(completed))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JSON.readTree(answer).get("changed").asBoolean()).isTrue();
        String again = mvc.perform(post(path).header("X-API-Key", allowed.apiKey()).contentType("application/json").content(completed))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JSON.readTree(again).get("changed").asBoolean()).isFalse();
        mvc.perform(post(path).header("X-API-Key", allowed.apiKey()).contentType("application/json").content("{\"state\":\"ACCEPTED\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/integration/v1/need-requests/" + UUID.randomUUID() + "/status").header("X-API-Key", allowed.apiKey())
                .contentType("application/json").content(completed)).andExpect(status().isNotFound());
        mvc.perform(post(path).header("X-API-Key", allowed.apiKey()).contentType("application/json").content("{\"state\":\"DONE\"}"))
                .andExpect(status().isBadRequest());

        OutboundRequest row = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(row.getState()).isEqualTo(OutboundRequestState.COMPLETED);
        assertThat(row.getExternalId()).isEqualTo("WO-88");
        assertThat(needRepository.findById(need.getId()).orElseThrow().getState()).isEqualTo(MaintenanceNeedState.OPEN);
        assertThat(eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(AssetMaintenanceNeedEvent::getEventType).contains(MaintenanceNeedEventType.ACTION_COMPLETED);
    }

    // ================================================================== the panel

    @Test
    @DisplayName("the panel: a mapped button saved from the form, shown on the need page, pressed there, and listed with its Excel")
    void thePanelRoundTrip() throws Exception {
        var admin = new com.hnp.backendofflinefirst.security.AppUserDetails(requester, Set.of("ADMIN"), Set.of(
                "GET:/maintenance-needs", "POST:/maintenance-needs/{id}/actions/{actionId}", "GET:/outbound-actions",
                "POST:/outbound-actions", "POST:/outbound-requests/{id}/retry", Capabilities.SCOPE_PLANT_WIDE));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(post("/outbound-actions").with(user(admin)).with(csrf())
                        .param("label", "درخواست کالا " + suffix).param("targetId", String.valueOf(targetId)).param("onPanel", "true")
                        .param("active", "true").param("oneOpen", "true").param("bodyShape", "MAPPED")
                        .param("qKey", "qty", "").param("qLabel", "تعداد", "").param("qKind", "SHORT_TEXT", "SHORT_TEXT")
                        .param("qRequired", "true", "false").param("qPrefill", "NONE", "NONE").param("qOptions", "[]", "[]")
                        .param("rowPath", "Item.Asset", "Item.Note", "")
                        .param("rowSource", "asset.code", "const:TEXT", "")
                        .param("rowConstant", "", "Pump, main", "")
                        .param("rowTimeFormat", "", "", "").param("rowSendAs", "AS_IS", "AS_IS", "AS_IS")
                        .param("rowWhenEmpty", "REQUIRED", "OMIT", "OMIT")
                        .param("rowSupUnits", "OWN", "OWN", "OWN").param("rowSupCount", "ALL", "ALL", "ALL")
                        .param("rowSupAs", "CODES", "CODES", "CODES"))
                .andExpect(status().is3xxRedirection());
        Long actionId = jdbc.queryForObject("SELECT id FROM outbound_actions WHERE label = ?", Long.class, "درخواست کالا " + suffix);
        BodyMapping saved = BodyMapping.parse(jdbc.queryForObject("SELECT body_mapping::text FROM outbound_actions WHERE id = ?",
                String.class, actionId));
        // A constant with a comma survives: repeated fields are read with getParameterValues.
        assertThat(saved.rows()).extracting(BodyRow::path).containsExactly("Item.Asset", "Item.Note");
        assertThat(saved.rows().get(1).constant()).isEqualTo("Pump, main");

        String page = mvc.perform(get("/maintenance-needs/" + need.getId()).with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("data-outbound-card").contains("درخواست کالا " + suffix).contains("answer_qty");

        mvc.perform(post("/maintenance-needs/" + need.getId() + "/actions/" + actionId).with(user(admin)).with(csrf())
                .param("answer_qty", "3")).andExpect(status().is3xxRedirection());
        delivery.drain();
        JsonNode body = JSON.readTree(RECEIVED.getFirst().body());
        assertThat(body.at("/Item/Asset").asText()).isEqualTo(asset.getAssetCode());
        assertThat(body.at("/Item/Note").asText()).isEqualTo("Pump, main");

        // The history: one card for the request, «ثبت شد» and «ارسال شد» as its two steps.
        String history = mvc.perform(get("/maintenance-needs/" + need.getId()).with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(history).containsOnlyOnce("data-event=\"REQUEST\"").containsOnlyOnce("data-event=\"ACTION_REQUESTED\"")
                .containsOnlyOnce("data-event=\"ACTION_SENT\"").contains("tone-info\">ارسال شد<");

        String list = mvc.perform(get("/outbound-requests").param("subject", "MAINTENANCE_NEED").param("recordId", String.valueOf(need.getId())).with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).contains("درخواست کالا " + suffix).contains("data-request-state=\"SENT\"");
        mvc.perform(get("/outbound-requests/export").with(user(admin))).andExpect(status().isOk());
        String targets = mvc.perform(get("/outbound-actions").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(targets).contains("CMMS " + suffix).doesNotContain(TOKEN).doesNotContain("s3cr3t");
        mvc.perform(get("/outbound-actions/" + actionId + "/edit").with(user(admin))).andExpect(status().isOk());
        mvc.perform(get("/outbound-actions/" + actionId + "/preview").with(user(admin))).andExpect(status().isOk());
        mvc.perform(get("/outbound-actions/export").with(user(admin))).andExpect(status().isOk());
        String needs = mvc.perform(get("/maintenance-needs").param("state", "ALL").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(needs).contains("درخواست خارجی");

        // «استاندارد + نگاشت‌شده» from the form: saved as BOTH, the typed nesting key dropped, checked on the edit page.
        mvc.perform(post("/outbound-actions").with(user(admin)).with(csrf())
                        .param("label", "هر دو " + suffix).param("targetId", String.valueOf(targetId)).param("onPanel", "true")
                        .param("active", "true").param("bodyShape", "BOTH").param("standardAt", "logsheetEvent")
                        .param("rowPath", "Item.Asset").param("rowSource", "asset.code").param("rowConstant", "")
                        .param("rowTimeFormat", "").param("rowSendAs", "AS_IS").param("rowWhenEmpty", "OMIT")
                        .param("rowSupUnits", "OWN").param("rowSupCount", "ALL")
                        .param("rowSupAs", "CODES"))
                .andExpect(status().is3xxRedirection());
        Long bothId = jdbc.queryForObject("SELECT id FROM outbound_actions WHERE label = ?", Long.class, "هر دو " + suffix);
        assertThat(jdbc.queryForObject("SELECT body_shape FROM outbound_actions WHERE id = ?", String.class, bothId))
                .isEqualTo("BOTH");
        assertThat(BodyMapping.parse(jdbc.queryForObject("SELECT body_mapping::text FROM outbound_actions WHERE id = ?",
                String.class, bothId)).standardAt()).isNull();
        String bothEdit = mvc.perform(get("/outbound-actions/" + bothId + "/edit").with(user(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(bothEdit).containsPattern("value=\"BOTH\" id=\"shapeBoth\"\\s+checked");
        assertThat(mvc.perform(get("/outbound-actions").with(user(admin))).andReturn().getResponse().getContentAsString())
                .contains("استاندارد + کلیدهای دلخواه (1 کلید)");

        // A refused save keeps what was typed: a row with a path and no value is refused, and the form
        // comes back with the label, every row, the questions and the answer pointers — not an empty
        // form (found live: ten typed rows were lost to one empty row). Nothing is stored.
        String refused = mvc.perform(post("/outbound-actions").with(user(admin)).with(csrf())
                        .param("label", "رد شده " + suffix).param("targetId", String.valueOf(targetId)).param("onPanel", "true")
                        .param("active", "true").param("bodyShape", "MAPPED")
                        .param("qKey", "note").param("qLabel", "یادداشت کار").param("qKind", "SHORT_TEXT")
                        .param("qRequired", "false").param("qPrefill", "NONE").param("qOptions", "")
                        .param("rowPath", "WO.Asset", "WO.When")
                        .param("rowSource", "asset.code", "")
                        .param("rowConstant", "", "").param("rowTimeFormat", "", "JALALI_DATE")
                        .param("rowSendAs", "AS_IS", "AS_IS").param("rowWhenEmpty", "REQUIRED", "NULL")
                        .param("rowSupUnits", "OWN", "OWN")
                        .param("rowSupCount", "ALL", "ALL").param("rowSupAs", "CODES", "CODES")
                        .param("ansExternalId", "/result/woNumber"))
                .andExpect(status().isOk()).andExpect(view().name("outbound-action-form"))
                .andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("WO.When").contains("یک مقدار ثابت")
                .contains("value=\"رد شده " + suffix + "\"").contains("value=\"WO.Asset\"")
                .contains("value=\"note\"").contains("value=\"/result/woNumber\"")
                .contains("answers.note")
                .contains("action=\"/outbound-actions\"").doesNotContain("پیش‌نمایش درخواست");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbound_actions WHERE label = ?", Integer.class,
                "رد شده " + suffix)).isZero();

        // The same on an edit: the saved button is untouched and the form posts back to it.
        String refusedEdit = mvc.perform(post("/outbound-actions/" + actionId).with(user(admin)).with(csrf())
                        .param("label", "ویرایش رد شده").param("targetId", String.valueOf(targetId)).param("onPanel", "true")
                        .param("bodyShape", "MAPPED").param("rowPath", "X.Y").param("rowSource", ""))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(refusedEdit).contains("value=\"ویرایش رد شده\"")
                .contains("action=\"/outbound-actions/" + actionId + "\"");
        assertThat(jdbc.queryForObject("SELECT label FROM outbound_actions WHERE id = ?", String.class, actionId))
                .isEqualTo("درخواست کالا " + suffix);
    }

    @Test
    @DisplayName("a choice shows «کلاس ۱» and sends 11 — as a number or as text — and a priority is sent as the target's own code")
    void aChoiceSendsItsCodeAndAFieldIsTranslated() throws Exception {
        MockMvc mvc = panel();
        String label = "کد گزینه " + suffix;
        var save = codedButton(label, "NUMBER");
        mvc.perform(post("/outbound-actions").params(save).with(user(admin())).with(csrf())).andExpect(status().is3xxRedirection());
        Long actionId = jdbc.queryForObject("SELECT id FROM outbound_actions WHERE label = ?", Long.class, label);

        // The page shows the text and never the code; a posted code is not an answer.
        String page = mvc.perform(get("/maintenance-needs/" + need.getId()).with(user(admin())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("<option value=\"کلاس ۱\">کلاس ۱</option>").doesNotContain("value=\"11\"");
        signIn();
        assertThatThrownBy(() -> press(need.getId(), actionId, Map.of("cls", "11", "qty", "2"), requester.getId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("از فهرست نیست");
        assertThatThrownBy(() -> press(need.getId(), actionId, Map.of("cls", "کلاس ۱", "qty", "دو"), requester.getId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("باید عدد باشد");

        mvc.perform(post("/maintenance-needs/" + need.getId() + "/actions/" + actionId).with(user(admin())).with(csrf())
                .param("answer_cls", "کلاس ۱").param("answer_qty", "۱۰۰")).andExpect(status().is3xxRedirection());
        delivery.drain();
        JsonNode body = JSON.readTree(RECEIVED.getFirst().body());
        assertThat(body.at("/WO/Class").isNumber()).isTrue();
        assertThat(body.at("/WO/Class").asInt()).isEqualTo(11);
        assertThat(body.at("/WO/ClassName").asText()).isEqualTo("کلاس ۱");
        assertThat(body.at("/WO/Qty").toString()).isEqualTo("\"100\"");
        assertThat(body.at("/WO/Priority").toString()).isEqualTo("5");
        // Asked for as a number: a personnel code that is not one goes out as the text it is.
        assertThat(body.at("/WO/Boss").asText()).isEqualTo(supervisorPrimary.getPersonnelCode());
        assertThat(body.at("/WO/Place").asText()).isNotBlank();
        // The envelope carries both: the code under answers, the text under answerLabels.
        assertThat(body.at("/data/answers/cls").toString()).isEqualTo("11");
        assertThat(body.at("/data/answers/qty").toString()).isEqualTo("100");
        assertThat(body.at("/data/answerLabels")).isEqualTo(JSON.readTree("{\"cls\":\"کلاس ۱\"}"));
        String stored = jdbc.queryForObject("SELECT answers::text FROM outbound_requests WHERE need_id = ?", String.class, need.getId());
        assertThat(JSON.readTree(stored).at("/cls")).isEqualTo(JSON.readTree("{\"label\":\"کلاس ۱\",\"value\":11}"));

        // The edit page brings every part back, and saving it unchanged is not a new version.
        String edit = mvc.perform(get("/outbound-actions/" + actionId + "/edit").with(user(admin())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(edit).contains("[[&quot;کلاس ۱&quot;,&quot;11&quot;],[&quot;کلاس ۲&quot;,&quot;15&quot;]]")
                .contains("[[&quot;" + need.getPriority().name() + "&quot;,&quot;5&quot;]]");
        mvc.perform(post("/outbound-actions/" + actionId).params(save).with(user(admin())).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT mapping_version FROM outbound_actions WHERE id = ?", Integer.class, actionId)).isEqualTo(1);

        // The same codes as text.
        mvc.perform(post("/outbound-actions/" + actionId).params(codedButton(label, "TEXT")).with(user(admin())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT mapping_version FROM outbound_actions WHERE id = ?", Integer.class, actionId)).isEqualTo(2);
        signIn();
        press(need.getId(), actionId, Map.of("cls", "کلاس ۲", "qty", "1"), requester.getId());
        delivery.drain();
        assertThat(JSON.readTree(RECEIVED.getLast().body()).at("/WO/Class").toString()).isEqualTo("\"15\"");
    }

    @Test
    @DisplayName("the type filter offers what recent needs carry while types are free text, and keeps a chosen type it no longer lists")
    void theTypeFilterNeverLosesAType() throws Exception {
        OutboundAction action = action("نوع‌دار", OutboundBodyShape.STANDARD, false,
                new Filters(List.of("RETIRED-TYPE"), List.of(), List.of(), List.of()), List.of(), null, AnswerMapping.defaults());
        String page = panel().perform(get("/outbound-actions/" + action.getId() + "/edit").with(user(admin())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).containsPattern("name=\"filterNeedType\" value=\"RETIRED-TYPE\"\\s+checked")
                .containsPattern("name=\"filterNeedType\" value=\"" + java.util.regex.Pattern.quote(need.getNeedTypeCode()) + "\"");
    }

    @Test
    @DisplayName("a value the map does not list is sent as it is, or counts as empty — and then a required key refuses the press")
    void aValueNotInTheMap() throws Exception {
        for (boolean keep : List.of(true, false)) {
            OutboundAction action = action("تبدیل " + keep, OutboundBodyShape.MAPPED, false, Filters.none(), List.of(),
                    new BodyMapping(List.of(new BodyRow("P", "need.priority", null, null, null, null, WhenEmpty.OMIT, true, null,
                            new OutboundActionDefinition.ValueMap(List.of(new OutboundActionDefinition.MappedValue("نیست", "1")),
                                    OutboundActionDefinition.ValueType.NUMBER, keep))), null), AnswerMapping.defaults());
            if (keep) {
                press(need.getId(), action.getId(), Map.of(), requester.getId());
                delivery.drain();
                assertThat(JSON.readTree(RECEIVED.getLast().body()).get("P").asText()).isEqualTo(need.getPriority().name());
            } else {
                assertThatThrownBy(() -> press(need.getId(), action.getId(), Map.of(), requester.getId()))
                        .isInstanceOf(IllegalStateException.class).hasMessageContaining("«" + need.getPriority().name() + "»");
            }
        }
    }

    @Test
    @DisplayName("every catalogue field is listed once under a heading, can be saved in one button, and builds")
    void everyCatalogueFieldBuilds() throws Exception {
        List<BodyRow> rows = new ArrayList<>();
        for (OutboundCatalogue.Entry entry : OutboundCatalogue.entries()) {
            if (!OutboundCatalogue.isOffered(entry.key(), com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED)) {
                continue; // Another kind of record's; RecordActionIntegrationTest builds those.
            }
            rows.add(new BodyRow("F" + rows.size(), entry.key(), null, null, null, null, WhenEmpty.NULL, false, null));
        }
        for (int from = 0; from < rows.size(); from += OutboundActionDefinition.MAX_ROWS) {
            List<BodyRow> part = rows.subList(from, Math.min(rows.size(), from + OutboundActionDefinition.MAX_ROWS));
            OutboundAction action = action("همه " + from, OutboundBodyShape.MAPPED, false, Filters.none(), List.of(),
                    new BodyMapping(part, null), AnswerMapping.defaults());
            press(need.getId(), action.getId(), Map.of(), requester.getId());
            delivery.drain();
            assertThat(JSON.readTree(RECEIVED.getLast().body())).hasSize(part.size());
        }
    }

    @Test
    @DisplayName("the live preview and the sample answer: an unsaved form answered by the real builder and reader, nothing stored or sent")
    void theDraftPanels() throws Exception {
        MockMvc mvc = panel();
        long actions = jdbc.queryForObject("SELECT count(*) FROM outbound_actions", Long.class);
        var draft = codedButton("پیش‌نویس", "NUMBER");
        draft.set("previewNeedId", String.valueOf(need.getId()));
        draft.remove("targetId"); // A draft without its target chosen yet still shows its body.
        JsonNode shown = JSON.readTree(mvc.perform(post("/outbound-actions/draft-preview").params(draft).with(user(admin())).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(shown.get("error").isNull()).isTrue();
        assertThat(JSON.readTree(shown.at("/draft/body").asText()).at("/WO/Class").asInt()).isEqualTo(11);
        assertThat(JSON.readTree(shown.at("/draft/body").asText()).has("data")).isTrue();
        // BOTH: the keys being written, without the envelope that would push them off the panel.
        assertThat(JSON.readTree(shown.at("/draft/ownKeys").asText())).hasSize(1).allMatch(JsonNode::isObject);

        draft.set("previewNeedId", "999999999");
        assertThat(JSON.readTree(mvc.perform(post("/outbound-actions/draft-preview").params(draft).with(user(admin())).with(csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).get("error").asText()).isNotBlank();
        // A key without a name is refused by its value, not silently dropped with what was chosen.
        assertThat(JSON.readTree(mvc.perform(post("/outbound-actions/draft-preview").with(user(admin())).with(csrf())
                        .param("bodyShape", "MAPPED").param("rowPath", "").param("rowSource", "asset.code"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).get("error").asText())
                .contains("کد تجهیز").contains("نام کلید");

        JsonNode trial = JSON.readTree(mvc.perform(post("/outbound-actions/answer-trial").with(user(admin())).with(csrf())
                        .param("ansExternalId", "/result/no").param("trialStatus", "200").param("trialBody", "{\"result\":{\"no\":\"WO-1\"}}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(trial.at("/trial/externalId").asText()).isEqualTo("WO-1");
        assertThat(JSON.readTree(mvc.perform(post("/outbound-actions/answer-trial").with(user(admin())).with(csrf())
                        .param("ansExternalId", "result").param("trialStatus", "200"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).get("error").asText())
                .contains("JSON Pointer");

        var viewer = new com.hnp.backendofflinefirst.security.AppUserDetails(requester, Set.of("ADMIN"),
                Set.of("GET:/outbound-actions", Capabilities.SCOPE_PLANT_WIDE));
        for (String path : List.of("/outbound-actions/draft-preview", "/outbound-actions/answer-trial")) {
            assertThat(mvc.perform(post(path).with(user(viewer)).with(csrf())).andReturn().getResponse().getStatus()).isIn(302, 403);
        }
        assertThat(mvc.perform(get("/outbound-actions/options/operational-units").param("q", "OU-" + suffix).with(user(viewer)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("OU-" + suffix);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbound_actions", Long.class)).isEqualTo(actions);
        assertThat(requestsOfNeed(need.getId())).isEmpty();
        assertThat(RECEIVED).isEmpty();
    }

    // ================================================================== helpers

    private MockMvc panel() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private com.hnp.backendofflinefirst.security.AppUserDetails admin() {
        return new com.hnp.backendofflinefirst.security.AppUserDetails(requester, Set.of("ADMIN"), Set.of(
                "GET:/maintenance-needs", "POST:/maintenance-needs/{id}/actions/{actionId}", "GET:/outbound-actions",
                "POST:/outbound-actions", Capabilities.SCOPE_PLANT_WIDE));
    }

    /** MockMvc clears the security context after a request; a direct service call needs one again. */
    private void signIn() {
        var user = admin();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** The button form as the page posts it: every repeated control, in order, the hidden ones too. */
    private org.springframework.util.LinkedMultiValueMap<String, String> codedButton(String label, String valueType) {
        var form = new org.springframework.util.LinkedMultiValueMap<String, String>();
        form.add("label", label);
        form.add("onPanel", "true");
        form.add("targetId", String.valueOf(targetId));
        form.add("active", "true");
        form.add("bodyShape", "BOTH");
        String[][] questions = {
                {"cls", "کلاس کاری", "CHOICE", "true", "NONE", valueType, "[[\"کلاس ۱\",\"11\"],[\"کلاس ۲\",\"15\"],[\"\",\"\"]]"},
                {"qty", "تعداد", "NUMBER", "true", "NONE", "TEXT", "[]"}};
        String[] questionNames = {"qKey", "qLabel", "qKind", "qRequired", "qPrefill", "qValueType", "qOptions"};
        for (String[] q : questions) {
            for (int i = 0; i < q.length; i++) {
                form.add(questionNames[i], q[i]);
            }
        }
        String map = "[[\"" + need.getPriority().name() + "\",\"5\"]]";
        String[][] rows = {
                {"WO.Class", "answers.cls", "AS_IS", "[]"}, {"WO.ClassName", "answers.cls.label", "NUMBER", "[]"},
                {"WO.Qty", "answers.qty", "TEXT", "[]"}, {"WO.Priority", "need.priority", "AS_IS", map},
                {"WO.Place", "asset.location.name", "AS_IS", "[]"}, {"WO.Boss", OutboundCatalogue.FIRST_SUPERVISOR, "NUMBER", "[]"}};
        for (String[] r : rows) {
            form.add("rowPath", r[0]);
            form.add("rowSource", r[1]);
            form.add("rowSendAs", r[2]);
            form.add("rowMap", r[3]);
            form.add("rowMapType", "NUMBER");
            form.add("rowMapKeep", "false");
            form.add("rowConstant", "stale");
            form.add("rowTimeFormat", "ISO_UTC");
            form.add("rowWhenEmpty", "REQUIRED");
            form.add("rowSupUnits", "OWN");
            form.add("rowSupCount", "ALL");
            form.add("rowSupAs", "CODES");
        }
        return form;
    }

    // ================================================================== a request keeps what it was made with (V90)

    @Test
    @DisplayName("a request made for one server never follows its system to another by itself: neither the body nor a credential")
    void aRequestStaysWithTheServerItWasMadeFor() {
        OutboundRequest request = press(need.getId(), plain(true).getId(), Map.of(), requester.getId());
        ANSWERS.add(new Answer(503, "", Map.of()));
        delivery.drain();
        assertThat(state(request)).isEqualTo(OutboundRequestState.QUEUED);

        // The old secrets do not move either: an administrator types the new server's.
        assertThatThrownBy(() -> move(OTHER_SERVER, "", "new-header"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("سرور دیگری");
        assertThatThrownBy(() -> move(OTHER_SERVER, "tok-new", ""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("X-Client-Secret");
        assertThat(targetService.require(targetId).getUrl()).isEqualTo(url("/cmms"));

        move(OTHER_SERVER, "tok-new", "new-header");
        delivery.drain();
        assertThat(ELSEWHERE).isEmpty();
        assertThat(state(request)).isEqualTo(OutboundRequestState.FAILED);
        assertThat(requestRepository.findById(request.getId()).orElseThrow().getLastError()).contains("سرور دیگری");

        assertThatThrownBy(() -> requestService.resend(request.getId(), requester.getId())).hasMessageContaining("سرور دیگری");
        assertThatThrownBy(() -> resendFromPage(request)).hasMessageContaining("سرور دیگری");
        assertThat(requestService.resendFailed(targetId, requester.getId())).isZero();
        delivery.drain();
        assertThat(ELSEWHERE).isEmpty();
        assertThat(requestService.moved(List.of(requestRepository.findById(request.getId()).orElseThrow()))).containsExactly(request.getId());

        // Sent there on purpose: the same request, with the new server's credentials only.
        requestService.readdress(request.getId(), requester.getId());
        ANSWERS.add(new Answer(200, "{\"externalId\":\"N-1\"}", Map.of()));
        delivery.drain();
        assertThat(ELSEWHERE).singleElement().satisfies(received -> {
            assertThat(received.body()).isEqualTo(RECEIVED.getFirst().body());
            assertThat(received.header("X-Event-Id")).isEqualTo(request.getId().toString());
            assertThat(received.header("Authorization")).isEqualTo("Bearer tok-new");
            assertThat(received.header("X-Client-Secret")).isEqualTo("new-header");
        });
        assertThat(RECEIVED).hasSize(1);
        assertThat(state(request)).isEqualTo(OutboundRequestState.ACCEPTED);
        assertThat(eventRepository.findByNeedIdOrderByOccurredAtAscIdAsc(need.getId()))
                .extracting(AssetMaintenanceNeedEvent::getNote).anySatisfy(note -> assertThat(note)
                        .contains("نشانی جدید", ":" + OTHER_SERVER.getAddress().getPort()));
    }

    @Test
    @DisplayName("a new credential or another path on the same server reaches what is waiting; moving back lets a refused one go")
    void theSameServerKeepsItsRequests() {
        OutboundRequest request = press(need.getId(), plain(false).getId(), Map.of(), requester.getId());
        targetService.update(targetId, target(url("/v2/cmms"), "tok-rotated", ""), requester.getId());
        delivery.drain();
        assertThat(RECEIVED).singleElement().satisfies(received -> {
            assertThat(received.path()).isEqualTo("/v2/cmms");
            assertThat(received.header("Authorization")).isEqualTo("Bearer tok-rotated");
            assertThat(received.header("X-Client-Secret")).isEqualTo("s3cr3t-value");
        });
        assertThat(state(request)).isEqualTo(OutboundRequestState.SENT);

        OutboundRequest waiting = press(need.getId(), plain(false).getId(), Map.of(), requester.getId());
        move(OTHER_SERVER, "tok-new", "new-header");
        delivery.drain();
        assertThat(state(waiting)).isEqualTo(OutboundRequestState.FAILED);
        move(SERVER, "tok-back", "back-header");
        requestService.resend(waiting.getId(), requester.getId());
        delivery.drain();
        assertThat(state(waiting)).isEqualTo(OutboundRequestState.SENT);
        assertThat(ELSEWHERE).isEmpty();
    }

    @Test
    @DisplayName("an answer is read by the rules of the press, whatever happened to the button since")
    void theAnswerIsReadByTheRulesOfThePress() {
        AnswerMapping atThePress = new AnswerMapping("/result/no", null, "/result/say", "/ok", "true", null);
        OutboundAction button = action("قاعدهٔ پاسخ", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null, atThePress);
        OutboundRequest changed = press(need.getId(), button.getId(), Map.of(), requester.getId());
        actionService.update(button.getId(), form(button.getLabel(), true, false, Filters.none(),
                new AnswerMapping("/other", null, null, "/status", "\"DONE\"", null)), requester.getId());
        String answer = "{\"ok\":true,\"result\":{\"no\":\"WO-9\",\"say\":\"ثبت شد\"}}";
        ANSWERS.add(new Answer(200, answer, Map.of()));
        delivery.drain();
        assertThat(requestRepository.findById(changed.getId()).orElseThrow()).satisfies(r -> {
            assertThat(r.getState()).isEqualTo(OutboundRequestState.ACCEPTED);
            assertThat(r.getExternalId()).isEqualTo("WO-9");
            assertThat(r.getExternalMessage()).isEqualTo("ثبت شد");
        });

        OutboundAction gone = action("حذف‌شونده", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null, atThePress);
        OutboundRequest orphan = press(need.getId(), gone.getId(), Map.of(), requester.getId());
        actionService.delete(gone.getId(), requester.getId());
        ANSWERS.add(new Answer(200, answer, Map.of()));
        delivery.drain();
        assertThat(requestRepository.findById(orphan.getId()).orElseThrow().getExternalId()).isEqualTo("WO-9");

        // Made before V90 by a button deleted since: nothing is known, so the default rules, as before.
        OutboundRequest old = press(need.getId(), plain(false).getId(), Map.of(), requester.getId());
        jdbc.update("UPDATE outbound_requests SET answer_mapping = NULL, answer_max_bytes = NULL WHERE id = ?", old.getId());
        ANSWERS.add(new Answer(200, "{\"externalId\":\"D-1\"}", Map.of()));
        delivery.drain();
        assertThat(requestRepository.findById(old.getId()).orElseThrow().getExternalId()).isEqualTo("D-1");
    }

    @Test
    @DisplayName("a request of a button that is off or deleted goes again only from the administrator's list, under its own id")
    void onlyTheListSendsForAButtonThatIsOff() {
        OutboundAction button = plain(false);
        OutboundRequest request = failed(button);
        actionService.update(button.getId(), form(button.getLabel(), false, false, Filters.none(), AnswerMapping.defaults()), requester.getId());
        for (int round = 0; round < 2; round++) {
            assertThatThrownBy(() -> resendFromPage(request)).isInstanceOf(IllegalStateException.class).hasMessageContaining("غیرفعال یا حذف");
            assertThat(requestService.resendFailed(targetId, requester.getId())).isZero();
            assertThat(state(request)).isEqualTo(OutboundRequestState.FAILED);
            assertThat(requestService.view(com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED, need.getId(),
                    requester.getId(), false, true).resendable()).isEmpty();
            requestService.resend(request.getId(), requester.getId());
            delivery.drain();
            assertThat(RECEIVED).hasSize(round + 1);
            assertThat(RECEIVED.getLast().header("X-Event-Id")).isEqualTo(request.getId().toString());
            jdbc.update("UPDATE outbound_requests SET state = 'FAILED' WHERE id = ?", request.getId());
            if (round == 0) {
                actionService.delete(button.getId(), requester.getId());
            }
        }
    }

    @Test
    @DisplayName("a record that no longer meets the button's conditions sends nothing again, from its page, the list or the bulk")
    void aResendNeedsTheConditionsOfTheButton() {
        OutboundAction button = action("متوسط", OutboundBodyShape.STANDARD, false,
                new Filters(List.of(), List.of(), List.of("MEDIUM"), List.of()), List.of(), null, AnswerMapping.defaults());
        OutboundRequest request = failed(button);
        assertThat(requestService.view(com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED, need.getId(),
                requester.getId(), false, true).resendable()).containsExactly(request.getId());
        jdbc.update("UPDATE asset_maintenance_needs SET priority = 'LOW' WHERE id = ?", need.getId());

        assertThatThrownBy(() -> resendFromPage(request)).hasMessageContaining("شرایط دکمه");
        assertThatThrownBy(() -> requestService.resend(request.getId(), requester.getId())).hasMessageContaining("شرایط دکمه");
        assertThat(requestService.resendFailed(targetId, requester.getId())).isZero();
        assertThat(state(request)).isEqualTo(OutboundRequestState.FAILED);

        jdbc.update("UPDATE asset_maintenance_needs SET priority = 'MEDIUM' WHERE id = ?", need.getId());
        resendFromPage(request);
        assertThat(state(request)).isEqualTo(OutboundRequestState.QUEUED);
    }

    @Test
    @DisplayName("the list offers the move only for a request whose system moved, and only to whoever holds its permission")
    void theListOffersTheMove() throws Exception {
        OutboundRequest request = failed(plain(false));
        move(OTHER_SERVER, "tok-new", "new-header");
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var mayRetry = new com.hnp.backendofflinefirst.security.AppUserDetails(requester, Set.of("ADMIN"), Set.of(
                "GET:/outbound-actions", "POST:/outbound-requests/{id}/retry", Capabilities.SCOPE_PLANT_WIDE));
        var mayMove = new com.hnp.backendofflinefirst.security.AppUserDetails(requester, Set.of("ADMIN"), Set.of(
                "GET:/outbound-actions", "POST:/outbound-requests/{id}/readdress", Capabilities.SCOPE_PLANT_WIDE));
        String path = "/outbound-requests/" + request.getId() + "/readdress";
        String row = "/outbound-requests/" + request.getId();

        assertThat(mvc.perform(get("/outbound-requests").param("targetId", "" + targetId).with(user(mayRetry))).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain(row);
        assertThat(mvc.perform(get("/outbound-requests").param("targetId", "" + targetId).with(user(mayMove))).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8)).contains(path).doesNotContain(row + "/retry");
        mvc.perform(post(path).with(user(mayRetry)).with(csrf()));
        assertThat(state(request)).isEqualTo(OutboundRequestState.FAILED);
        mvc.perform(post(path).with(user(mayMove)).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(state(request)).isEqualTo(OutboundRequestState.QUEUED);
        assertThat(jdbc.queryForList("""
                SELECT r.code FROM role_permissions rp JOIN roles r ON r.id = rp.role_id JOIN permissions p ON p.id = rp.permission_id
                WHERE p.code = 'POST:/outbound-requests/{id}/readdress'""", String.class)).contains("ADMIN").doesNotContain("OPERATOR");
    }

    @Test
    @DisplayName("the upgrade writes the same server name this code does, and each button's answer rules")
    void theUpgradeFillsWhatIsKnown() throws Exception {
        String migration = new String(getClass().getResourceAsStream("/db/migration/V90__outbound_request_binding.sql").readAllBytes(),
                StandardCharsets.UTF_8);
        List<String> updates = java.util.Arrays.stream(migration.split(";")).map(s -> s.replaceAll("(?m)^--.*$", "").trim())
                .filter(s -> s.startsWith("UPDATE outbound_requests")).toList();
        assertThat(updates).hasSize(2);
        AnswerMapping rules = new AnswerMapping("/no", null, null, null, null, null);
        OutboundRequest request = press(need.getId(), action("پیشین", OutboundBodyShape.STANDARD, false, Filters.none(), List.of(), null,
                rules).getId(), Map.of(), requester.getId());
        for (String[] address : new String[][]{
                {"HTTPS://Cmms.Plant.local:443/api?key=a:443/", "https://cmms.plant.local"},
                {"http://10.1.2.3:80", "http://10.1.2.3"}, {"http://10.1.2.3:8080/in", "http://10.1.2.3:8080"},
                {"https://cmms.plant.local:80/x", "https://cmms.plant.local:80"}, {"http://[::1]:9000/x", "http://[::1]:9000"}}) {
            jdbc.update("UPDATE outbound_targets SET url = ? WHERE id = ?", address[0], targetId);
            jdbc.update("UPDATE outbound_requests SET destination = NULL, answer_mapping = NULL WHERE id = ?", request.getId());
            updates.forEach(jdbc::update);
            OutboundRequest filled = requestRepository.findById(request.getId()).orElseThrow();
            assertThat(filled.getDestination()).isEqualTo(address[1]);
            assertThat(filled.getAnswerMaxBytes()).isEqualTo(OutboundActionService.DEFAULT_ANSWER_BYTES);
            assertThat(AnswerMapping.parse(filled.getAnswerMapping())).isEqualTo(rules);
            jdbc.update("UPDATE outbound_requests SET state = 'FAILED' WHERE id = ?", request.getId());
            assertThat(requestService.moved(List.of(requestRepository.findById(request.getId()).orElseThrow()))).isEmpty();
        }
    }

    @Test
    @DisplayName("at DEBUG no header value, credential or key in an address reaches the log, on a save or a refusal")
    void secretsStayOutOfTheLog() {
        var root = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("com.hnp.backendofflinefirst.service");
        var before = root.getLevel();
        var lines = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        lines.start();
        root.setLevel(ch.qos.logback.classic.Level.DEBUG);
        root.addAppender(lines);
        try {
            var typed = new OutboundTargetService.Form("LOG " + suffix, url("/x?key=SENTINEL-url"), true, OutboundAuthKind.BEARER, null, null,
                    "SENTINEL-token", List.of(new OutboundTargetService.HeaderForm("X-Pass", "SENTINEL-header", true)));
            Long id = targetService.create(typed, requester.getId()).target().getId();
            targetService.update(id, typed, requester.getId());
            targetService.headers(id);
            targetService.require(id);
            var refused = new OutboundTargetService.Form("LOG " + suffix, url("/x"), true, OutboundAuthKind.BEARER, null, null, "SENTINEL-token",
                    List.of(new OutboundTargetService.HeaderForm("X-Pass", "SENTINEL-header\n", true),
                            new OutboundTargetService.HeaderForm("X-Pass", "SENTINEL-twice", true)));
            assertThatThrownBy(() -> targetService.update(id, refused, requester.getId())).isInstanceOf(IllegalArgumentException.class);
            assertThat(typed.toString() + new OutboundTargetService.WithSecret(targetService.require(id), "SENTINEL-signing"))
                    .doesNotContain("SENTINEL");
        } finally {
            root.detachAppender(lines);
            root.setLevel(before);
        }
        List<String> written = lines.list.stream().map(e -> e.getFormattedMessage() + (e.getThrowableProxy() == null ? ""
                : ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(e.getThrowableProxy()))).toList();
        assertThat(written).anyMatch(l -> l.contains("OutboundTargetService.create") && l.contains("X-Pass"));
        assertThat(written).noneMatch(l -> l.contains("SENTINEL"));
    }

    // ================================================================== two workers (R-84)

    /** Another application instance: its own pass lock and its own claims. */
    private OutboundDelivery otherWorker() {
        return context.getAutowireCapableBeanFactory().createBean(OutboundDelivery.class);
    }

    @Test
    @DisplayName("while one worker waits for a slow receiver, another sends what is behind it, and nothing is sent twice")
    void twoWorkersShareTheQueue() {
        OutboundAction button = plain(false);
        List<OutboundRequest> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(press(need.getId(), button.getId(), Map.of(), requester.getId()));
        }
        OutboundDelivery other = otherWorker();
        int[] sentByOther = new int[1];
        // The first request is in flight and leased; the four behind it are claimed by nobody yet.
        MEANWHILE.set(() -> sentByOther[0] = other.drain());
        assertThat(delivery.drain()).isEqualTo(1);
        assertThat(sentByOther[0]).isEqualTo(4);
        assertThat(RECEIVED).extracting(r -> r.header("X-Event-Id"))
                .containsExactlyInAnyOrderElementsOf(all.stream().map(r -> r.getId().toString()).toList());
        assertThat(all).allSatisfy(r -> {
            OutboundRequest row = requestRepository.findById(r.getId()).orElseThrow();
            assertThat(row.getState()).isEqualTo(OutboundRequestState.SENT);
            assertThat(row.getAttempts()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("a worker whose lease ran out neither gives up nor reschedules what another worker is sending")
    void aLateFailureIsDropped() {
        OutboundRequest request = press(need.getId(), plain(false).getId(), Map.of(), requester.getId());
        ANSWERS.add(new Answer(500, "", Map.of()));
        long leased = System.currentTimeMillis() + 600_000;
        // Attempts are 2 here, so the late failure would have ended the request for good.
        MEANWHILE.set(() -> takeOver(request, leased));
        delivery.drain();
        OutboundRequest row = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(row.getState()).isEqualTo(OutboundRequestState.QUEUED);
        assertThat(row.getNextAttemptAt()).isEqualTo(leased);
        assertThat(row.getLastError()).isNull();
        assertThat(row.getLastStatusCode()).isNull();
    }

    @Test
    @DisplayName("a late success is kept: the receiver has the request, whoever asked")
    void aLateSuccessIsKept() {
        OutboundRequest request = press(need.getId(), plain(false).getId(), Map.of(), requester.getId());
        MEANWHILE.set(() -> takeOver(request, System.currentTimeMillis() + 600_000));
        delivery.drain();
        assertThat(state(request)).isEqualTo(OutboundRequestState.SENT);
    }

    private void takeOver(OutboundRequest request, long leasedUntil) {
        jdbc.update("UPDATE outbound_requests SET attempts = attempts + 1, last_attempt_at = last_attempt_at + 1, next_attempt_at = ? WHERE id = ?",
                leasedUntil, request.getId());
    }

    private OutboundRequestState state(OutboundRequest request) {
        return requestRepository.findById(request.getId()).orElseThrow().getState();
    }

    private OutboundAction plain(boolean oneOpen) {
        return action("دکمه " + UUID.randomUUID().toString().substring(0, 6), OutboundBodyShape.STANDARD, oneOpen, Filters.none(), List.of(), null,
                AnswerMapping.defaults());
    }

    private OutboundRequest failed(OutboundAction button) {
        OutboundRequest request = press(need.getId(), button.getId(), Map.of(), requester.getId());
        jdbc.update("UPDATE outbound_requests SET state = 'FAILED' WHERE id = ?", request.getId());
        return request;
    }

    private OutboundRequest resendFromPage(OutboundRequest request) {
        return requestService.resendFrom(com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED, need.getId(),
                request.getId(), requester.getId());
    }

    private OutboundTargetService.Form target(String url, String secret, String headerSecret) {
        return new OutboundTargetService.Form("CMMS " + suffix, url, true, OutboundAuthKind.BEARER, null, null, secret,
                List.of(new OutboundTargetService.HeaderForm("X-Client-Secret", headerSecret, true)));
    }

    private void move(HttpServer to, String secret, String headerSecret) {
        targetService.update(targetId, target("http://127.0.0.1:" + to.getAddress().getPort() + "/cmms", secret, headerSecret), requester.getId());
    }

    private OutboundActionService.Form form(String label, boolean active, boolean oneOpen, Filters filters, AnswerMapping answer) {
        return new OutboundActionService.Form(OutboundActionService.Shown.ON_NEEDS, label, targetId, active, oneOpen, filters,
                List.of(), OutboundBodyShape.STANDARD, null, answer, null, List.of());
    }

    private OutboundAction action(String label, OutboundBodyShape shape, boolean oneOpen, Filters filters,
                                  List<Question> questions, BodyMapping mapping, AnswerMapping answer) {
        return actionService.create(new OutboundActionService.Form(OutboundActionService.Shown.ON_NEEDS, label + " " + suffix, targetId, true, oneOpen, filters,
                questions, shape, mapping, answer, null, List.of()), requester.getId());
    }

    private static BodyRow field(String path, String field, boolean required) {
        return new BodyRow(path, field, null, null, null, null, WhenEmpty.OMIT, required, null);
    }

    private static BodyRow constant(String path, ConstantType type, String value) {
        return new BodyRow(path, null, type, value, null, null, WhenEmpty.OMIT, false, null);
    }

    private static String url(String path) {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort() + path;
    }

    private void seed() {
        long now = System.currentTimeMillis();
        suffix = Long.toString(System.nanoTime(), 36).toUpperCase() + UUID.randomUUID().toString().substring(0, 4);
        parentUnitId = unitRepository.save(unit("OUP-" + suffix, null)).getId();
        unitId = unitRepository.save(unit("OU-" + suffix, parentUnitId)).getId();
        requester = person("ob-req-" + suffix, "درخواست‌دهنده " + suffix, "REQ-" + suffix);
        supervisorLow = person("ob-s1-" + suffix, "سرپرست ۱", "A-" + suffix);
        supervisorPrimary = person("ob-s2-" + suffix, "سرپرست اصلی", "B-" + suffix);
        parentSupervisor = person("ob-sp-" + suffix, "سرپرست مادر", "C-" + suffix);
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id) VALUES (?, ?)", unitId, supervisorLow.getId());
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id, is_primary) VALUES (?, ?, TRUE)", unitId, supervisorPrimary.getId());
        jdbc.update("INSERT INTO unit_supervisors (unit_id, user_id) VALUES (?, ?)", parentUnitId, parentSupervisor.getId());

        Location location = new Location();
        location.setCode("OLOC-" + suffix);
        location.setName("OLOC-" + suffix);
        location.setCreatedAt(now);
        location.setUpdatedAt(now);
        locationId = locationRepository.save(location).getId();
        SubFunction sf = new SubFunction();
        sf.setCode("OSF-" + suffix);
        sf.setName("OSF-" + suffix);
        sf.setTag("OTAG-" + suffix);
        sf.setCreatedAt(now);
        sf.setUpdatedAt(now);
        hierarchyService.applySubFunctionParent(sf, AssetHierarchyService.SCOPE_LOCATION, locationId);
        subFunctionId = hierarchyService.saveSubFunction(sf).getId();
        AssetClass assetClass = new AssetClass();
        assetClass.setName("پمپ " + suffix);
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        classId = classRepository.save(assetClass).getId();
        FieldDefinition field = new FieldDefinition();
        field.setClassId(classId);
        field.setKey("temp");
        field.setLabel("دما");
        field.setDataType("number");
        field.setUnit("°C");
        field.setRequired(false);
        field.setOrder(1);
        field.setVersion(1);
        field.setCreatedAt(now);
        field.setUpdatedAt(now);
        fieldId = fieldRepository.save(field).getId();
        AssetEntry entry = new AssetEntry();
        entry.setAssetCode("OA-" + suffix);
        entry.setAssetName("پمپ تغذیه");
        entry.setClassId(classId);
        entry.setSubFunctionId(subFunctionId);
        entry.setActive(true);
        entry.setCreatedAt(now);
        entry.setUpdatedAt(now);
        asset = assetRepository.save(entry);

        ruleId = jdbc.queryForObject("""
                INSERT INTO alarm_rules (name, scope, trigger_severity, expected_action, active, created_at, updated_at)
                VALUES (?, 'FIELDS', 'DANGER', 'اعزام مکانیک', TRUE, ?, ?) RETURNING id
                """, Long.class, "OB rule " + suffix, now, now);
        alarmId = jdbc.queryForObject("""
                INSERT INTO alarms (alarm_rule_id, asset_id, field_definition_id, field_key, field_label, field_unit,
                                    operational_unit_id, state, severity, priority, trigger_severity, consecutive_readings,
                                    clear_after_readings, expected_action, occurrence_count, condition_met_at,
                                    first_reading_at, last_reading_at, last_value, created_at, updated_at)
                VALUES (?, ?, ?, 'temp', 'دما', '°C', ?, 'OPEN', 'DANGER', 'HIGH', 'DANGER', 1, 1, 'اعزام مکانیک', 1,
                        ?, ?, ?, '120', ?, ?) RETURNING id
                """, Long.class, ruleId, asset.getId(), fieldId, unitId, now, now, now, now, now);

        AssetMaintenanceNeed row = new AssetMaintenanceNeed();
        row.setAssetId(asset.getId());
        row.setAssetCode(asset.getAssetCode());
        row.setAssetName(asset.getAssetName());
        row.setNeedTypeCode("BEARING");
        row.setNeedTypeLabel("تعویض بیرینگ");
        row.setPriority(MaintenanceNeedPriority.MEDIUM);
        row.setState(MaintenanceNeedState.OPEN);
        row.setDescription("صدای غیرعادی یاتاقان");
        row.assignUnits(List.of(unitId), null);
        row.setAlarmId(alarmId);
        row.setRaisedByUserId(requester.getId());
        row.setRaisedAt(now);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        need = needRepository.save(row);
    }

    private static OperationalUnit unit(String code, Long parentId) {
        OperationalUnit unit = new OperationalUnit();
        unit.setCode(code);
        unit.setName(code);
        unit.setParentId(parentId);
        unit.setCreatedAt(1L);
        unit.setUpdatedAt(1L);
        return unit;
    }

    private User person(String username, String fullName, String personnelCode) {
        User user = new User();
        user.setUsername(username);
        user.setFullName(fullName);
        user.setPersonnelCode(personnelCode);
        user.setPasswordHash("x");
        user.setActive(true);
        return userRepository.save(user);
    }

    private OutboundRequest press(Long needId, Long actionId, Map<String, String> answers, Long actorId) {
        return requestService.press(com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED, needId, actionId,
                answers, OutboundRequestService.Presser.panel(actorId));
    }

    private List<OutboundRequest> requestsOfNeed(Long needId) {
        return requestRepository.findBySubjectAndRecordIdOrderByRequestedAtDesc(
                com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED, needId);
    }

    private List<OutboundRequestService.Available> offered(AssetMaintenanceNeed need) {
        return requestService.view(com.hnp.backendofflinefirst.domain.OutboundSubjectType.MAINTENANCE_NEED, need.getId(),
                requester.getId(), false, true).buttons();
    }
}
