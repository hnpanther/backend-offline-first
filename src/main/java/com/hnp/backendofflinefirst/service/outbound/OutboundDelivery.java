package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.repository.OutboundRequestRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetHeaderRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.service.alarm.AlarmSettings;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Sends queued requests to their target systems (V71) — the drain of {@code outbound_requests},
 * on its own thread, with the alarm webhook's rules: claimed and leased in one short transaction,
 * POSTed with none open, the outcome written in another; no redirects; the target checked against
 * the allow-list before every request; at-least-once, deduplicated by the receiver on
 * {@code X-Event-Id} (the request's id, the same on every attempt and every resend).
 *
 * <h2>What the answer decides</h2>
 * <table>
 *   <tr><th>Answer</th><th>Request</th></tr>
 *   <tr><td>2xx, the success condition (if any) holds, a number found</td><td>{@code ACCEPTED}</td></tr>
 *   <tr><td>2xx, no number found</td><td>{@code SENT}</td></tr>
 *   <tr><td>2xx, the success condition does not hold</td><td>{@code REJECTED}, with the answer's message</td></tr>
 *   <tr><td>4xx except 408 and 429</td><td>{@code REJECTED} at once — sending the same body again will not help</td></tr>
 *   <tr><td>anything else, or no answer</td><td>retried with backoff; {@code FAILED} after the attempts in force</td></tr>
 * </table>
 *
 * <p>Of the answer only three values are kept, each bounded — the number (100), a link (500) and a
 * message (500) — read with the button's JSON Pointers from at most {@code answer_max_bytes}.
 * Nothing in the answer ever changes the record.
 */
@Component
@Slf4j
public class OutboundDelivery {

    static final int MAX_PER_PASS = 500;
    static final int MAX_EXTERNAL_ID = 100;
    static final int MAX_TEXT = 500;
    static final String MOVED = "نشانی سامانهٔ مقصد پیش از ارسال به سرور دیگری رفت؛ درخواست فرستاده نشد.";
    static final String USER_AGENT = "logsheet-outbound/1";

    private final AlarmSettings settings;
    private final AppSettingsService appSettings;
    private final OutboundRequestRepository requestRepository;
    private final OutboundTargetRepository targetRepository;
    private final OutboundTargetHeaderRepository headerRepository;
    private final ActionSubjects subjects;
    private final OutboundCredentialPolicy credentialPolicy;
    private final SignedWebhookPost sender;
    private final TransactionTemplate requiresNew;
    private final ReentrantLock lock = new ReentrantLock();
    private final ThreadPoolExecutor nudges;

    public OutboundDelivery(AlarmSettings settings, AppSettingsService appSettings,
                              OutboundRequestRepository requestRepository,
                              OutboundTargetRepository targetRepository,
                              OutboundTargetHeaderRepository headerRepository,
                              ActionSubjects subjects,
                              OutboundCredentialPolicy credentialPolicy,
                              SignedWebhookPost sender,
                              PlatformTransactionManager transactionManager) {
        this.settings = settings;
        this.appSettings = appSettings;
        this.requestRepository = requestRepository;
        this.targetRepository = targetRepository;
        this.headerRepository = headerRepository;
        this.subjects = subjects;
        this.credentialPolicy = credentialPolicy;
        this.sender = sender;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.nudges = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1),
                runnable -> {
                    Thread thread = new Thread(runnable, "outbound-requests");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.DiscardPolicy());
    }

    /** Retries and anything a lost nudge left behind. Only nudges: the shared scheduler thread never POSTs. */
    @Scheduled(fixedDelayString = "${app.alarm.webhook.poll-ms:15000}",
               initialDelayString = "${app.alarm.webhook.initial-delay-ms:20000}")
    public void scheduledNudge() {
        nudge();
    }

    /**
     * Asks the background thread to send what is due. A press nudges after its commit; off in
     * tests with {@code app.alarm.webhook.immediate=false}, where a test calls {@link #drain()}.
     */
    public void nudge() {
        if (!settings.isWebhookImmediate()) {
            return;
        }
        nudgeNow();
    }

    void nudgeNow() {
        try {
            nudges.execute(() -> {
                try {
                    drain();
                } catch (RuntimeException e) {
                    log.warn("Outbound request pass failed: {}", e.getMessage());
                }
            });
        } catch (RejectedExecutionException ignored) {
            // A pass is already waiting, or we are shutting down; the schedule covers both.
        }
    }

    /** The attempts in force — the same «تعداد تلاش ارسال» as the alarm webhooks (V70). */
    public int maxAttempts() {
        return appSettings.effectiveAlarmWebhookMaxAttempts(settings.getMaxAttempts());
    }

    /**
     * Sends every due request, each claimed just before its own POST: a lease taken for a batch
     * would run out on the last rows while the first ones wait for a slow receiver, and another
     * worker would send them too (R-84). Blocks while another pass in this JVM runs.
     *
     * @return how many requests were attempted
     */
    public int drain() {
        lock.lock();
        try {
            long leaseMs = (long) settings.getConnectTimeoutMs() + settings.getRequestTimeoutMs() + 60_000L;
            int maxAttempts = maxAttempts();
            int attempted = 0;
            while (attempted < MAX_PER_PASS) {
                OutboundRequest claimed = claim(leaseMs);
                if (claimed == null) {
                    break;
                }
                deliver(claimed, maxAttempts);
                attempted++;
            }
            return attempted;
        } finally {
            lock.unlock();
        }
    }

    /** What one attempt came to. {@code state} null: failed, to be retried or given up on. */
    record Outcome(OutboundRequestState state, Integer statusCode, String error, String externalId,
                   String externalUrl, String externalMessage) {}

    /** The next due request, leased to this pass and its attempt counted; null when none is due. */
    OutboundRequest claim(long leaseMs) {
        return requiresNew.execute(status -> {
            long now = System.currentTimeMillis();
            List<UUID> due = requestRepository.lockDue(now, 1);
            if (due.isEmpty()) {
                return null;
            }
            requestRepository.lease(due, now, now + leaseMs);
            return requestRepository.findById(due.get(0)).orElse(null);
        });
    }

    /** Whether the row is still the attempt this pass claimed: after an expired lease another pass has counted its own. */
    private static boolean owns(OutboundRequest row, OutboundRequest claimed) {
        return row.getState() == OutboundRequestState.QUEUED && row.getAttempts() == claimed.getAttempts()
                && Objects.equals(row.getLastAttemptAt(), claimed.getLastAttemptAt());
    }

    void deliver(OutboundRequest request, int maxAttempts) {
        Prepared prepared = requiresNew.execute(status -> prepare(request));
        Outcome outcome;
        if (prepared == null) {
            return;
        } else if (prepared.refused() != null) {
            outcome = prepared.refused();
        } else {
            outcome = post(request, prepared);
        }
        requiresNew.executeWithoutResult(status -> record(request, outcome, maxAttempts));
    }

    /**
     * The target, its headers decrypted now, and how to read the answer — as the button said at the
     * press. {@code refused} is set when nothing may be sent.
     */
    record Prepared(OutboundTarget target, List<Map.Entry<String, String>> headers,
                    OutboundActionDefinition.AnswerMapping answer, int answerMaxBytes, Outcome refused) {}

    private Prepared prepare(OutboundRequest request) {
        OutboundTarget target = targetRepository.findByIdForShare(request.getTargetId()).orElse(null);
        if (target == null || !target.isActive()) {
            // Switched off between the claim and now: give the attempt back, as the alarm webhook does.
            requestRepository.findByIdForUpdate(request.getId()).filter(row -> owns(row, request)).ifPresent(row -> {
                row.setAttempts(Math.max(0, row.getAttempts() - 1));
                row.setNextAttemptAt(System.currentTimeMillis());
                requestRepository.save(row);
            });
            return null;
        }
        OutboundActionDefinition.AnswerMapping answer = request.getAnswerMapping() == null
                ? OutboundActionDefinition.AnswerMapping.defaults()
                : OutboundActionDefinition.AnswerMapping.parse(request.getAnswerMapping());
        int maxBytes = request.getAnswerMaxBytes() == null ? OutboundActionService.DEFAULT_ANSWER_BYTES
                : request.getAnswerMaxBytes();
        if (!OutboundTargetService.origin(target.getUrl()).equals(request.getDestination())) {
            // The system was moved to another server: neither this body nor a credential goes there by itself.
            return new Prepared(target, List.of(), answer, maxBytes,
                    new Outcome(OutboundRequestState.FAILED, null, MOVED, null, null, null));
        }
        try {
            return new Prepared(target, credentialPolicy.headersFor(target,
                    headerRepository.findByTargetIdOrderByPositionAsc(target.getId())), answer, maxBytes, null);
        } catch (IllegalStateException e) {
            // The key cannot open the stored credential — say so; never the value.
            return new Prepared(target, List.of(), answer, maxBytes, new Outcome(null, null, e.getMessage(), null, null, null));
        }
    }

    Outcome post(OutboundRequest request, Prepared prepared) {
        SignedWebhookPost.Response response = sender.send(new SignedWebhookPost.Request(
                prepared.target().getUrl(), request.getId().toString(), request.getSubject().eventType(),
                request.getBody().getBytes(StandardCharsets.UTF_8), prepared.target().getSigningSecret(),
                null, USER_AGENT, prepared.headers()), prepared.answerMaxBytes());
        return read(response, prepared.answer());
    }

    /** Decides the state from one answer. Package-private for the table test. */
    static Outcome read(SignedWebhookPost.Response response, OutboundActionDefinition.AnswerMapping mapping) {
        Integer status = response.statusCode();
        JsonNode body = parse(response);
        String message = limit(textAt(body, mapping.messagePointer()), MAX_TEXT);
        if (response.delivered()) {
            String externalId = externalId(response, body, mapping);
            String url = limit(textAt(body, mapping.urlPointer()), MAX_TEXT);
            if (mapping.successPointer() != null) {
                JsonNode actual = body == null ? null : body.at(JsonPointer.compile(mapping.successPointer()));
                JsonNode expected = mapping.successExpected();
                if (actual == null || actual.isMissingNode() || !actual.equals(expected)) {
                    return new Outcome(OutboundRequestState.REJECTED, status,
                            response.bodyTooLong() ? "پاسخ بزرگ‌تر از سقف تعیین‌شده بود و شرط موفقیت خوانده نشد."
                                    : "شرط موفقیت برقرار نبود.", externalId, url, message);
                }
            }
            return new Outcome(externalId != null ? OutboundRequestState.ACCEPTED : OutboundRequestState.SENT,
                    status, null, externalId, url, message);
        }
        if (status != null && status >= 400 && status < 500 && status != 408 && status != 429) {
            return new Outcome(OutboundRequestState.REJECTED, status, "HTTP " + status, null, null, message);
        }
        return new Outcome(null, status, response.error(), null, null, null);
    }

    private static String externalId(SignedWebhookPost.Response response, JsonNode body,
                                      OutboundActionDefinition.AnswerMapping mapping) {
        String value = null;
        if (mapping.externalIdHeader() != null) {
            String header = response.header(mapping.externalIdHeader());
            if (header != null && mapping.externalIdHeader().equalsIgnoreCase(OutboundActionDefinition.AnswerMapping.LOCATION)) {
                String path = header.replaceAll("[?#].*$", "").replaceAll("/+$", "");
                header = path.substring(path.lastIndexOf('/') + 1);
            }
            value = header;
        }
        if (value == null || value.isBlank()) {
            value = textAt(body, mapping.externalIdPointer());
        }
        if (value == null || value.isBlank()) {
            return null;
        }
        // A number goes on a page and into a CSV: printable, one line, bounded.
        String clean = value.trim().replaceAll("\\p{Cntrl}", "");
        return clean.isEmpty() ? null : limit(clean, MAX_EXTERNAL_ID);
    }

    private static JsonNode parse(SignedWebhookPost.Response response) {
        if (response.body() == null || response.body().length == 0 || response.bodyTooLong()) {
            return null;
        }
        try {
            return OutboundActionDefinition.JSON.readTree(response.body());
        } catch (java.io.IOException e) {
            return null;
        }
    }

    private static String textAt(JsonNode body, String pointer) {
        if (body == null || pointer == null) {
            return null;
        }
        JsonNode node = body.at(JsonPointer.compile(pointer));
        if (node.isMissingNode() || node.isNull() || node.isContainerNode()) {
            return null;
        }
        String text = node.asText().trim();
        return text.isEmpty() ? null : text.replaceAll("\\p{Cntrl}", " ");
    }

    private void record(OutboundRequest claimed, Outcome outcome, int maxAttempts) {
        // Locked: the receiver may report a status through the integration API while its answer
        // to this POST is being recorded. Whoever commits second sees the first one's state.
        OutboundRequest row = requestRepository.findByIdForUpdate(claimed.getId()).orElse(null);
        if (row == null || row.getState() != OutboundRequestState.QUEUED) {
            return;
        }
        boolean received = outcome.state() == OutboundRequestState.ACCEPTED || outcome.state() == OutboundRequestState.SENT;
        if (!received && !owns(row, claimed)) {
            // Another pass took this request over. That it was received is a fact whoever asked; a failure is the new owner's to judge.
            log.warn("Outbound request {}: a late result of attempt {} was dropped, attempt {} is under way", row.getId(),
                    claimed.getAttempts(), row.getAttempts());
            return;
        }
        long now = System.currentTimeMillis();
        row.setLastStatusCode(outcome.statusCode());
        row.setUpdatedAt(now);
        OutboundEvent event = null;
        String eventNote = OutboundRequestService.historyNote(row);
        if (outcome.state() != null) {
            row.setState(outcome.state());
            row.setLastError(limit(outcome.error(), MAX_TEXT));
            if (outcome.externalId() != null) {
                row.setExternalId(outcome.externalId());
            }
            if (outcome.externalUrl() != null) {
                row.setExternalUrl(outcome.externalUrl());
            }
            if (outcome.externalMessage() != null) {
                row.setExternalMessage(outcome.externalMessage());
            }
            event = OutboundEvent.of(outcome.state());
            if (outcome.externalId() != null) {
                eventNote += " — شماره: " + outcome.externalId();
            }
            if (outcome.state() == OutboundRequestState.REJECTED || outcome.state() == OutboundRequestState.FAILED) {
                eventNote += " — " + (outcome.externalMessage() != null ? outcome.externalMessage() : outcome.error());
            }
            log.info("Outbound request {} -> {} ({}, HTTP {})", row.getId(), outcome.state(), row.getTargetName(),
                    outcome.statusCode());
        } else {
            row.setLastError(limit(outcome.error(), MAX_TEXT));
            if (row.getAttempts() >= maxAttempts) {
                row.setState(OutboundRequestState.FAILED);
                event = OutboundEvent.FAILED;
                eventNote += " — " + outcome.error();
                log.error("Outbound request {} to '{}' gave up after {} attempts: {}", row.getId(),
                        row.getTargetName(), row.getAttempts(), outcome.error());
            } else {
                row.setNextAttemptAt(now + backoffMs(row.getAttempts()));
                log.warn("Outbound request {} to '{}' failed (attempt {}): {}", row.getId(), row.getTargetName(),
                        row.getAttempts(), outcome.error());
            }
        }
        requestRepository.save(row);
        if (event != null) {
            subjects.of(row.getSubject()).history(row, event, eventNote, null);
        }
    }

    /** 30 s, 1 min, 2 min, … capped at an hour — the alarm webhook's curve. */
    static long backoffMs(int attempts) {
        int exponent = Math.max(0, Math.min(attempts - 1, 20));
        return Math.min(30_000L << exponent, 60 * 60_000L);
    }

    private static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    @PreDestroy
    void shutdown() {
        nudges.shutdownNow();
    }
}
