package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.IntegrationFormScope;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.entity.ApiKey;
import com.hnp.backendofflinefirst.repository.ApiKeyRepository;
import com.hnp.backendofflinefirst.security.ApiKeyCredentials;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Administrative lifecycle of integration API keys: issue, pause, resume, revoke.
 *
 * <p>Verification is deliberately <b>not</b> here — see
 * {@link com.hnp.backendofflinefirst.security.ApiKeyAuthenticator} for why the hot path lives
 * outside the packages {@code LoggingAspect} advises.
 *
 * <p>Disable and revoke are separate actions because they answer different questions.
 * "Pause this integration while we migrate their server" must be reversible; "this key was
 * pasted into a public ticket" must not be. Collapsing them into one switch means either an
 * administrator cannot un-pause, or a leaked key can be quietly turned back on.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApiKeyService {

    private static final int MAX_CLIENT_NAME_LENGTH = 255;
    private static final int MAX_DESCRIPTION_LENGTH = 1000;
    private static final int MAX_REVOKE_REASON_LENGTH = 500;

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyScopeService scopeService;

    /**
     * The created key and its plaintext, which exists in this object and nowhere else.
     *
     * <p>The field is named {@code apiKey} so {@code LogSanitizer} masks it if this record ever
     * reaches a log line.
     */
    public record IssuedApiKey(ApiKey key, String apiKey) {}

    /**
     * Issues a key. The returned plaintext is shown to the administrator once and is then
     * unrecoverable — only its SHA-256 is stored. A lost key is re-issued, never recovered,
     * which is the property that makes the store worthless to whoever reads the database.
     */
    @Transactional
    public IssuedApiKey create(String clientName, String description, Long expiresAt, Long actorUserId) {
        return create(clientName, description, expiresAt, IntegrationKeyScope.UNRESTRICTED, actorUserId);
    }

    /**
     * Issues a key limited to {@code scope} (V20) — decided at issue, so a consumer never holds,
     * even for a minute, a key that reads more than it was meant to.
     */
    @Transactional
    public IssuedApiKey create(String clientName, String description, Long expiresAt,
                               IntegrationKeyScope scope, Long actorUserId) {
        return create(clientName, description, expiresAt, scope, IntegrationFormScope.NONE, actorUserId);
    }

    /**
     * Issues a key with both scopes (V68): what it may read of the log sheets, and of the form
     * filings. Both written in the issuing transaction, so no instant exists at which the key reads
     * more than it was meant to.
     */
    @Transactional
    public IssuedApiKey create(String clientName, String description, Long expiresAt,
                               IntegrationKeyScope scope, IntegrationFormScope formScope, Long actorUserId) {
        return create(clientName, description, expiresAt, scope, formScope, false, actorUserId);
    }

    /**
     * Issues a key with both scopes and the attachment grant (V69), all in the issuing
     * transaction. The grant is off unless the administrator ticks it.
     */
    @Transactional
    public IssuedApiKey create(String clientName, String description, Long expiresAt,
                               IntegrationKeyScope scope, IntegrationFormScope formScope,
                               boolean attachmentAccess, Long actorUserId) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(formScope, "formScope");
        String name = require(clientName, "Client name is required.");
        if (name.length() > MAX_CLIENT_NAME_LENGTH) {
            throw new IllegalArgumentException("Client name is too long.");
        }
        long now = System.currentTimeMillis();
        // "One live key per client" is enforced on non-revoked rows, so an expired or disabled
        // key blocks re-issue exactly as an active one does. Say which it is: the three
        // situations have three different next steps, and a single "an active key already
        // exists" was wrong about two of them — it sent an administrator looking for a live
        // integration that had in fact expired weeks earlier.
        apiKeyRepository.findLiveByClientName(name).ifPresent(existing -> {
            if (existing.isExpiredAt(now)) {
                throw new IllegalArgumentException("An expired API key already exists for this client.");
            }
            if (!existing.isActive()) {
                throw new IllegalArgumentException("A disabled API key already exists for this client.");
            }
            throw new IllegalArgumentException("An active API key already exists for this client.");
        });

        if (expiresAt != null && expiresAt <= now) {
            throw new IllegalArgumentException("API key expiry must be in the future.");
        }

        ApiKeyCredentials credentials = ApiKeyCredentials.generate();
        ApiKey key = new ApiKey();
        key.setClientName(name);
        key.setDescription(trimToNull(description, MAX_DESCRIPTION_LENGTH));
        key.setKeyId(credentials.keyId());
        key.setSecretHash(credentials.secretHash());
        key.setPrefix(credentials.displayPrefix());
        key.setActive(true);
        key.setCreatedAt(now);
        key.setCreatedByUserId(actorUserId);
        key.setExpiresAt(expiresAt);
        key.setAttachmentAccess(attachmentAccess);
        apiKeyRepository.save(key);
        scopeService.write(key, scope);
        scopeService.writeFormScope(key, formScope);

        // The key id, never the key. Whoever can read this log line can already read the
        // admin page; what they must not be able to do is replay the credential.
        log.info("Issued integration API key {} (keyId={}) for client '{}' by user {}, scope {}, forms {}, attachments {}",
                key.getId(), key.getKeyId(), key.getClientName(), actorUserId, describe(scope), describe(formScope),
                attachmentAccess);
        return new IssuedApiKey(key, credentials.presentedKey());
    }

    /** Reversible pause / resume. Refused on a revoked key — revocation is final. */
    @Transactional
    public ApiKey setActive(Long id, boolean active, Long actorUserId) {
        ApiKey key = require(id);
        if (key.isRevoked()) {
            throw new IllegalStateException("This API key is revoked and cannot be changed.");
        }
        if (key.isActive() == active) {
            throw new IllegalStateException(active
                    ? "This API key is already active."
                    : "This API key is already disabled.");
        }
        key.setActive(active);
        apiKeyRepository.save(key);
        log.info("User {} {} integration API key {} (client='{}')",
                actorUserId, active ? "enabled" : "disabled", id, key.getClientName());
        return key;
    }

    /**
     * Changes what an issued key may read. Takes effect on the consumer's next request — the
     * scope is read per request, never cached on the principal.
     *
     * <p>Refused on a revoked key: revocation is final, and editing a dead key's scope would make
     * the page suggest it still matters.
     */
    @Transactional
    public ApiKey updateScope(Long id, IntegrationKeyScope scope, Long actorUserId) {
        Objects.requireNonNull(scope, "scope");
        ApiKey key = require(id);
        if (key.isRevoked()) {
            throw new IllegalStateException("This API key is revoked and cannot be changed.");
        }
        scopeService.write(key, scope);
        log.info("User {} set the scope of integration API key {} (client='{}') to {}",
                actorUserId, id, key.getClientName(), describe(scope));
        return key;
    }

    /**
     * Changes both scopes of an issued key in one transaction — the panel's dialog edits them
     * together, and saving half of it would leave the key reading what nobody chose.
     */
    @Transactional
    public ApiKey updateScope(Long id, IntegrationKeyScope scope, IntegrationFormScope formScope, Long actorUserId) {
        Objects.requireNonNull(formScope, "formScope");
        ApiKey key = updateScope(id, scope, actorUserId);
        scopeService.writeFormScope(key, formScope);
        log.info("User {} set the form scope of integration API key {} (client='{}') to {}",
                actorUserId, id, key.getClientName(), describe(formScope));
        return key;
    }

    /**
     * Changes both scopes and the attachment grant (V69) in one transaction — the dialog edits all
     * three together. The grant is saved on the key row, so the change is one audited update.
     */
    @Transactional
    public ApiKey updateScope(Long id, IntegrationKeyScope scope, IntegrationFormScope formScope,
                              boolean attachmentAccess, Long actorUserId) {
        ApiKey key = updateScope(id, scope, formScope, actorUserId);
        if (key.isAttachmentAccess() != attachmentAccess) {
            key.setAttachmentAccess(attachmentAccess);
            apiKeyRepository.save(key);
            log.info("User {} {} attachment downloads for integration API key {} (client='{}')",
                    actorUserId, attachmentAccess ? "allowed" : "withdrew", id, key.getClientName());
        }
        return key;
    }

    /**
     * Whether the key may report the status of need requests (V71) — the integration API's one
     * write. Its own switch: a read scope never implies it.
     */
    @Transactional
    public ApiKey setNeedStatusWrite(Long id, boolean allowed, Long actorUserId) {
        ApiKey key = apiKeyRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("API key not found."));
        if (key.isNeedStatusWrite() != allowed) {
            if (key.isRevoked()) {
                throw new IllegalStateException("A revoked API key cannot be changed.");
            }
            key.setNeedStatusWrite(allowed);
            apiKeyRepository.save(key);
            log.info("User {} {} need-request status reports for integration API key {} (client='{}')",
                    actorUserId, allowed ? "allowed" : "withdrew", id, key.getClientName());
        }
        return key;
    }

    private static String describe(IntegrationFormScope scope) {
        return scope.mode() == IntegrationFormScope.Mode.SELECTED
                ? "SELECTED" + scope.formIds().stream().sorted().toList()
                : scope.mode().name();
    }

    /** For the log: ids and status names only — nothing a reader of the log could not already see. */
    private static String describe(IntegrationKeyScope scope) {
        if (scope.isUnrestricted()) {
            return "unrestricted";
        }
        return "categories=" + (scope.categoryIds() == null ? "all" : scope.categoryIds().stream().sorted().toList())
                + " statuses=" + (scope.statuses() == null ? "all" : scope.statusesColumn());
    }

    /**
     * Permanent. The row stays so past {@code api_key_usage} rows remain attributable and so
     * the client name is not silently freed for reuse under a different owner.
     */
    @Transactional
    public ApiKey revoke(Long id, String reason, Long actorUserId) {
        ApiKey key = require(id);
        if (key.isRevoked()) {
            throw new IllegalStateException("This API key is already revoked.");
        }
        key.setRevokedAt(System.currentTimeMillis());
        key.setRevokedBy(actorUserId);
        key.setRevokeReason(trimToNull(reason, MAX_REVOKE_REASON_LENGTH));
        // Cleared as well, so a reader checking only `active` still sees a dead key.
        key.setActive(false);
        apiKeyRepository.save(key);
        log.info("User {} revoked integration API key {} (client='{}', reason='{}')",
                actorUserId, id, key.getClientName(), key.getRevokeReason());
        return key;
    }

    @Transactional(readOnly = true)
    public Page<ApiKey> list(String q, Pageable pageable) {
        return apiKeyRepository.search(q == null || q.isBlank() ? null : q.trim(), pageable);
    }

    @Transactional(readOnly = true)
    public ApiKey get(Long id) {
        return require(id);
    }

    private ApiKey require(Long id) {
        return apiKeyRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("API key not found."));
    }

    private static String require(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String trimToNull(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
