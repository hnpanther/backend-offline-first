package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.domain.OutboundRequestState;
import com.hnp.backendofflinefirst.domain.OutboundAuthKind;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.entity.OutboundTarget;
import com.hnp.backendofflinefirst.entity.OutboundTargetHeader;
import com.hnp.backendofflinefirst.repository.OutboundRequestRepository;
import com.hnp.backendofflinefirst.repository.OutboundActionRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetHeaderRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookEndpointService;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Target systems — «سامانه‌های مقصد» (V71). An administrator registers the address, how the target
 * authenticates this server, and up to five fixed headers; the server generates the signing secret.
 *
 * <ul>
 *   <li>The address passes the same guard as an alarm receiver ({@link AlarmWebhookTargetPolicy},
 *       {@code app.alarm.webhook.allowed-hosts}), here and before every request.</li>
 *   <li>A credential or secret header is write-only: typed once, stored encrypted, shown afterwards
 *       only as «تنظیم شده». A blank field on an edit keeps what is stored.</li>
 *   <li>Moving a target to another server asks for its credential and secret headers again, and the
 *       requests waiting for the old server do not follow (V90).</li>
 *   <li>Deleting a target that a button still uses is refused; switch the button off or point it
 *       elsewhere first. Requests still queued for a deleted target are failed with a reason.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OutboundTargetService {

    static final int MAX_NAME = 100;

    private final OutboundTargetRepository targetRepository;
    private final OutboundTargetHeaderRepository headerRepository;
    private final OutboundActionRepository actionRepository;
    private final OutboundRequestRepository requestRepository;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private final OutboundSecretCipher cipher;
    private final OutboundDelivery delivery;

    /** One fixed header as typed. {@code value} blank on a secret header keeps the stored one. */
    public record HeaderForm(String name, @JsonIgnore String value, boolean secret) {

        /** Never the value, here or in JSON: a service call is written to the log at DEBUG. */
        @Override
        public String toString() {
            return "HeaderForm[" + name + ", secret=" + secret + "]";
        }
    }

    /** The add / edit form. {@code secret} blank on an edit keeps the stored credential. */
    public record Form(String name, String url, boolean active, OutboundAuthKind authKind, String authHeaderName,
                       String authUsername, String secret, List<HeaderForm> headers) {

        @Override
        public String toString() {
            return "Form[" + name + ", " + authKind + ", headers=" + headers + "]";
        }
    }

    /** A target as saved, with its signing secret — the one moment the secret is shown. */
    public record WithSecret(OutboundTarget target, String signingSecret) {

        @Override
        public String toString() {
            return "WithSecret[" + target.getId() + "]";
        }
    }

    /** The server an address is on: scheme, host and port. Another path of it is still the same system. */
    static String origin(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean usual = port == -1 || port == ("https".equals(scheme) ? 443 : 80);
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (usual ? "" : ":" + port);
    }

    @Transactional(readOnly = true)
    public List<OutboundTarget> all() {
        return targetRepository.findAllByOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public OutboundTarget require(Long id) {
        return targetRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("سامانهٔ مقصد پیدا نشد."));
    }

    @Transactional(readOnly = true)
    public List<OutboundTargetHeader> headers(Long targetId) {
        return headerRepository.findByTargetIdOrderByPositionAsc(targetId);
    }

    @Transactional
    public WithSecret create(Form form, Long actorUserId) {
        OutboundTarget target = new OutboundTarget();
        apply(target, form, null);
        String secret = AlarmWebhookEndpointService.newSigningSecret();
        target.setSigningSecret(secret);
        long now = System.currentTimeMillis();
        target.setCreatedAt(now);
        target.setUpdatedAt(now);
        target.setCreatedByUserId(actorUserId);
        targetRepository.save(target);
        writeHeaders(target.getId(), form.headers());
        log.info("User {} registered outbound target {} '{}' -> {}", actorUserId, target.getId(), target.getName(),
                AlarmWebhookEndpointService.displayTarget(target.getUrl()));
        return new WithSecret(target, secret);
    }

    @Transactional
    public OutboundTarget update(Long id, Form form, Long actorUserId) {
        OutboundTarget target = require(id);
        boolean wasActive = target.isActive();
        String before = origin(target.getUrl());
        apply(target, form, id);
        boolean moved = !before.equals(origin(target.getUrl()));
        long now = System.currentTimeMillis();
        target.setUpdatedAt(now);
        targetRepository.save(target);
        writeHeaders(id, form.headers());
        log.info("User {} updated outbound target {} '{}' -> {} (active={})", actorUserId, id, target.getName(),
                AlarmWebhookEndpointService.displayTarget(target.getUrl()), target.isActive());
        if (moved) {
            // What waits for the old server is refused now, not at its next retry an hour from here.
            int waiting = requestRepository.makeDue(id, now);
            log.warn("User {} moved outbound target {} from {} to {}; {} waiting request(s) will not follow", actorUserId, id,
                    before, origin(target.getUrl()), waiting);
        }
        if (moved || !wasActive && target.isActive()) {
            afterCommit(delivery::nudge);
        }
        return target;
    }

    @Transactional
    public WithSecret regenerateSecret(Long id, Long actorUserId) {
        OutboundTarget target = require(id);
        String secret = AlarmWebhookEndpointService.newSigningSecret();
        target.setSigningSecret(secret);
        target.setUpdatedAt(System.currentTimeMillis());
        targetRepository.save(target);
        log.info("User {} regenerated the signing secret of outbound target {} '{}'", actorUserId, id, target.getName());
        return new WithSecret(target, secret);
    }

    @Transactional
    public void delete(Long id, Long actorUserId) {
        OutboundTarget target = require(id);
        if (actionRepository.existsByTargetId(id)) {
            throw new IllegalStateException("دکمه‌ای هنوز به این سامانه می‌فرستد؛ اول آن را به سامانهٔ دیگری ببرید یا حذف کنید.");
        }
        long now = System.currentTimeMillis();
        for (OutboundRequest queued : requestRepository.findByTargetIdAndState(id, OutboundRequestState.QUEUED)) {
            queued.setState(OutboundRequestState.FAILED);
            queued.setLastError("سامانهٔ مقصد پیش از ارسال حذف شد.");
            queued.setUpdatedAt(now);
            requestRepository.save(queued);
        }
        for (OutboundTargetHeader header : headerRepository.findByTargetIdOrderByPositionAsc(id)) {
            headerRepository.delete(header);
        }
        targetRepository.delete(target);
        log.info("User {} deleted outbound target {} '{}'", actorUserId, id, target.getName());
    }

    // ------------------------------------------------------------------ validation

    private void apply(OutboundTarget target, Form form, Long selfId) {
        String name = form.name() == null ? "" : form.name().trim();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new IllegalArgumentException("نام سامانهٔ مقصد لازم است و حداکثر ۱۰۰ نویسه دارد.");
        }
        targetRepository.findByNameIgnoreCase(name).filter(other -> !other.getId().equals(selfId))
                .ifPresent(other -> {
                    throw new IllegalArgumentException("سامانهٔ مقصدی با همین نام هست.");
                });
        URI url = targetPolicy.validate(form.url());
        OutboundAuthKind kind = form.authKind() == null ? OutboundAuthKind.NONE : form.authKind();
        String secret = form.secret() == null ? "" : form.secret().trim();
        boolean kindChanged = target.getAuthKind() != kind;
        boolean moved = selfId != null && !origin(target.getUrl()).equals(origin(url.toString()));

        String headerName = null;
        String username = null;
        if (kind == OutboundAuthKind.API_KEY_HEADER) {
            headerName = form.authHeaderName() == null || form.authHeaderName().isBlank()
                    ? null : form.authHeaderName().trim();
            if (headerName != null) {
                OutboundCredentialPolicy.validateHeaderName(headerName, "کلید");
            }
        }
        if (kind == OutboundAuthKind.BASIC) {
            username = form.authUsername() == null ? "" : form.authUsername().trim();
            if (username.isEmpty() || username.length() > 200 || username.contains(":")) {
                throw new IllegalArgumentException("نام کاربری Basic لازم است، حداکثر ۲۰۰ نویسه و بدون «:».");
            }
            OutboundCredentialPolicy.validateHeaderValue(username, "نام کاربری");
        }
        if (kind == OutboundAuthKind.NONE) {
            target.setAuthSecretEnc(null);
        } else if (!secret.isEmpty()) {
            OutboundCredentialPolicy.validateHeaderValue(secret, "رمز یا توکن");
            target.setAuthSecretEnc(encrypt(secret));
        } else if (moved) {
            throw new IllegalArgumentException("نشانی به سرور دیگری رفته است؛ کلید، توکن یا گذرواژهٔ همان سرور را بنویسید. رمز سرور قبلی برای آن فرستاده نمی‌شود.");
        } else if (kindChanged || target.getAuthSecretEnc() == null) {
            throw new IllegalArgumentException("برای «" + kind.labelFa() + "» مقدار کلید، توکن یا گذرواژه را بنویسید.");
        }
        target.setName(name);
        target.setUrl(url.toString());
        target.setActive(form.active());
        target.setAuthKind(kind);
        target.setAuthHeaderName(headerName);
        target.setAuthUsername(username);
        validateHeaders(form.headers(), selfId, moved);
    }

    private void validateHeaders(List<HeaderForm> headers, Long targetId, boolean moved) {
        List<HeaderForm> wanted = nonEmpty(headers);
        if (wanted.size() > OutboundCredentialPolicy.MAX_HEADERS) {
            throw new IllegalArgumentException("حداکثر ۵ هدر ثابت مجاز است.");
        }
        Map<String, OutboundTargetHeader> stored = storedByName(targetId);
        Set<String> names = new HashSet<>();
        for (HeaderForm header : wanted) {
            String name = header.name().trim();
            OutboundCredentialPolicy.validateHeaderName(name, "هدر ثابت");
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("هدر «" + name + "» دو بار آمده است.");
            }
            String value = header.value() == null ? "" : header.value().trim();
            OutboundTargetHeader existing = stored.get(name.toLowerCase(Locale.ROOT));
            boolean keepsStored = value.isEmpty() && header.secret() && existing != null && existing.isSecret();
            if (keepsStored && moved) {
                throw new IllegalArgumentException("نشانی به سرور دیگری رفته است؛ مقدار هدر محرمانهٔ «" + name
                        + "» را برای همان سرور دوباره بنویسید یا آن هدر را بردارید.");
            }
            if (!keepsStored) {
                OutboundCredentialPolicy.validateHeaderValue(value, name);
            }
        }
    }

    /** Writes the headers by difference: kept secret values stay as stored, never re-sent through the page. */
    private void writeHeaders(Long targetId, List<HeaderForm> headers) {
        Map<String, OutboundTargetHeader> stored = storedByName(targetId);
        List<OutboundTargetHeader> next = new ArrayList<>();
        int position = 1;
        for (HeaderForm header : nonEmpty(headers)) {
            String name = header.name().trim();
            String value = header.value() == null ? "" : header.value().trim();
            OutboundTargetHeader existing = stored.get(name.toLowerCase(Locale.ROOT));
            OutboundTargetHeader row = new OutboundTargetHeader();
            row.setTargetId(targetId);
            row.setPosition(position++);
            row.setName(name);
            row.setSecret(header.secret());
            if (value.isEmpty() && header.secret() && existing != null && existing.isSecret()) {
                row.setValueStored(existing.getValueStored());
            } else {
                row.setValueStored(header.secret() ? encrypt(value) : value);
            }
            next.add(row);
        }
        headerRepository.deleteAll(headerRepository.findByTargetIdOrderByPositionAsc(targetId));
        headerRepository.flush();
        headerRepository.saveAll(next);
    }

    private Map<String, OutboundTargetHeader> storedByName(Long targetId) {
        Map<String, OutboundTargetHeader> out = new HashMap<>();
        if (targetId != null) {
            for (OutboundTargetHeader header : headerRepository.findByTargetIdOrderByPositionAsc(targetId)) {
                out.put(header.getName().toLowerCase(Locale.ROOT), header);
            }
        }
        return out;
    }

    private static List<HeaderForm> nonEmpty(List<HeaderForm> headers) {
        if (headers == null) {
            return List.of();
        }
        return headers.stream().filter(h -> h != null && h.name() != null && !h.name().isBlank()).toList();
    }

    private String encrypt(String plain) {
        if (!cipher.isConfigured()) {
            throw new IllegalStateException(cipher.keyProblem());
        }
        return cipher.encrypt(plain);
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
