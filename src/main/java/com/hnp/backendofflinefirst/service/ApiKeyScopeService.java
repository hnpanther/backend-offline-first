package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.IntegrationFormScope;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.domain.IntegrationLogSheetQuery;
import com.hnp.backendofflinefirst.domain.LogSheetStatus;
import com.hnp.backendofflinefirst.entity.ApiKey;
import com.hnp.backendofflinefirst.entity.ApiKeyCategory;
import com.hnp.backendofflinefirst.entity.ApiKeyForm;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.LogSheetCategory;
import com.hnp.backendofflinefirst.repository.ApiKeyCategoryRepository;
import com.hnp.backendofflinefirst.repository.ApiKeyFormRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.ApiKeyRepository;
import com.hnp.backendofflinefirst.repository.LogSheetCategoryRepository;
import com.hnp.backendofflinefirst.security.IntegrationClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads and writes what one integration API key may see (V20). The only place a key's scope is
 * assembled from its two stores — {@code api_keys.scope_statuses} and {@code api_key_categories}
 * — so no caller can read one and forget the other.
 */
@Service
@RequiredArgsConstructor
public class ApiKeyScopeService {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyCategoryRepository apiKeyCategoryRepository;
    private final LogSheetCategoryRepository categoryRepository;
    private final ApiKeyFormRepository apiKeyFormRepository;
    private final FormDefinitionRepository formDefinitionRepository;

    /**
     * The scope of the key making the current integration request.
     *
     * <p>Read on every request rather than cached on the principal at authentication, so a scope
     * an administrator narrows takes effect on the consumer's very next call. Two primary-key
     * lookups; the key row is already hot from authentication.
     *
     * @throws IllegalStateException without a client — fail closed rather than read everything
     */
    @Transactional(readOnly = true)
    public IntegrationKeyScope scopeOf(IntegrationClient client) {
        if (client == null || client.apiKeyId() == null) {
            throw new IllegalStateException("No integration client on this request.");
        }
        ApiKey key = apiKeyRepository.findById(client.apiKeyId())
                .orElseThrow(() -> new IllegalStateException("The authenticated API key no longer exists."));
        return scopeOf(key, categoryIdsOf(apiKeyCategoryRepository.findByApiKeyId(key.getId())));
    }

    /** Every listed key's scope, in two statements however many keys — for the admin page. */
    @Transactional(readOnly = true)
    public Map<Long, IntegrationKeyScope> scopesOf(Collection<ApiKey> keys) {
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<Long, Set<Long>> categoriesByKey = new HashMap<>();
        for (ApiKeyCategory row : apiKeyCategoryRepository.findByApiKeyIdIn(
                keys.stream().map(ApiKey::getId).toList())) {
            categoriesByKey.computeIfAbsent(row.getApiKeyId(), k -> new HashSet<>()).add(row.getCategoryId());
        }
        Map<Long, IntegrationKeyScope> out = new HashMap<>();
        for (ApiKey key : keys) {
            out.put(key.getId(), scopeOf(key, categoriesByKey.getOrDefault(key.getId(), Set.of())));
        }
        return out;
    }

    /**
     * Turns what an administrator ticked into a scope, refusing anything that is not a real
     * choice: an unknown category id, or a status the API does not expose. Nothing ticked in a
     * dimension is «no restriction» in that dimension.
     */
    @Transactional(readOnly = true)
    public IntegrationKeyScope parse(Collection<Long> categoryIds, Collection<String> statusNames) {
        Set<Long> categories = categoryIds == null ? Set.of()
                : categoryIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (!categories.isEmpty()) {
            Set<Long> known = categoryRepository.findAllById(categories).stream()
                    .map(LogSheetCategory::getId).collect(Collectors.toSet());
            if (!known.containsAll(categories)) {
                throw new IllegalArgumentException("Log sheet category not found.");
            }
        }
        Set<LogSheetStatus> statuses = new LinkedHashSet<>();
        if (statusNames != null) {
            for (String name : statusNames) {
                if (name == null || name.isBlank()) {
                    continue;
                }
                LogSheetStatus status = LogSheetStatus.fromNullable(name.trim());
                if (status == null || !IntegrationLogSheetQuery.EXPOSABLE_STATUSES.contains(status)) {
                    throw new IllegalArgumentException("Invalid API key status scope.");
                }
                statuses.add(status);
            }
        }
        return IntegrationKeyScope.of(categories, statuses);
    }

    /**
     * Makes {@code scope} the key's scope. Categories are written by difference, row by row: a
     * flush runs inserts before deletes, so delete-all-then-insert would collide on every
     * category kept (AGENTS.md #192), and {@code saveAll}/{@code deleteAll} would leave no audit
     * row (#193). The status column rides on the key's own save, which is audited.
     *
     * <p>Package-level callers only, inside their transaction: {@link ApiKeyService} owns when a
     * scope may change.
     */
    void write(ApiKey key, IntegrationKeyScope scope) {
        key.setScopeStatuses(scope.statusesColumn());
        apiKeyRepository.save(key);

        Set<Long> wanted = scope.categoryIds() == null ? Set.of() : scope.categoryIds();
        List<ApiKeyCategory> current = apiKeyCategoryRepository.findByApiKeyId(key.getId());
        Set<Long> kept = new HashSet<>();
        for (ApiKeyCategory row : current) {
            if (wanted.contains(row.getCategoryId())) {
                kept.add(row.getCategoryId());
            } else {
                apiKeyCategoryRepository.delete(row);
            }
        }
        for (Long categoryId : wanted) {
            if (!kept.contains(categoryId)) {
                apiKeyCategoryRepository.save(new ApiKeyCategory(key.getId(), categoryId));
            }
        }
    }

    // ── Form filings (V68) ───────────────────────────────────────────────────

    /**
     * Which form filings the key making the current request may read. Read per request, like
     * {@link #scopeOf(IntegrationClient)}, so a form withdrawn from a key stops on its next call.
     *
     * @throws IllegalStateException without a client — fail closed rather than read everything
     */
    @Transactional(readOnly = true)
    public IntegrationFormScope formScopeOf(IntegrationClient client) {
        if (client == null || client.apiKeyId() == null) {
            throw new IllegalStateException("No integration client on this request.");
        }
        ApiKey key = apiKeyRepository.findById(client.apiKeyId())
                .orElseThrow(() -> new IllegalStateException("The authenticated API key no longer exists."));
        return formScopeOf(key, formIdsOf(apiKeyFormRepository.findByApiKeyId(key.getId())));
    }

    /**
     * Whether the calling key may download attachment files (V69) — read on every request, like
     * both scopes, so withdrawing it applies to the consumer's next download.
     */
    @Transactional(readOnly = true)
    public boolean attachmentAccessOf(IntegrationClient client) {
        if (client == null || client.apiKeyId() == null) {
            throw new IllegalStateException("No integration client on this request.");
        }
        return apiKeyRepository.findById(client.apiKeyId())
                .map(ApiKey::isAttachmentAccess)
                .orElseThrow(() -> new IllegalStateException("The authenticated API key no longer exists."));
    }

    /** Every listed key's form scope, in one statement however many keys — for the admin page. */
    @Transactional(readOnly = true)
    public Map<Long, IntegrationFormScope> formScopesOf(Collection<ApiKey> keys) {
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<Long, Set<Long>> formsByKey = new HashMap<>();
        for (ApiKeyForm row : apiKeyFormRepository.findByApiKeyIdIn(
                keys.stream().map(ApiKey::getId).toList())) {
            formsByKey.computeIfAbsent(row.getApiKeyId(), k -> new HashSet<>()).add(row.getFormDefinitionId());
        }
        Map<Long, IntegrationFormScope> out = new HashMap<>();
        for (ApiKey key : keys) {
            out.put(key.getId(), formScopeOf(key, formsByKey.getOrDefault(key.getId(), Set.of())));
        }
        return out;
    }

    /**
     * Turns what an administrator chose into a form scope. A missing mode is {@code NONE}, the
     * narrowest; an unknown mode, an unknown form, and {@code SELECTED} with no form are refused —
     * the last because a key saved that way would read nothing while the page suggested it reads
     * the forms somebody meant to tick.
     */
    @Transactional(readOnly = true)
    public IntegrationFormScope parseFormScope(String modeName, Collection<Long> formIds) {
        if (modeName == null || modeName.isBlank()) {
            return IntegrationFormScope.NONE;
        }
        IntegrationFormScope.Mode mode;
        try {
            mode = IntegrationFormScope.Mode.valueOf(modeName.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid API key form scope.");
        }
        if (mode != IntegrationFormScope.Mode.SELECTED) {
            return mode == IntegrationFormScope.Mode.ALL ? IntegrationFormScope.ALL : IntegrationFormScope.NONE;
        }
        Set<Long> forms = formIds == null ? Set.of()
                : formIds.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (forms.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one form for this API key.");
        }
        Set<Long> known = formDefinitionRepository.findAllById(forms).stream()
                .map(FormDefinition::getId).collect(Collectors.toSet());
        if (!known.containsAll(forms)) {
            throw new IllegalArgumentException("Form definition not found.");
        }
        return IntegrationFormScope.selected(forms);
    }

    /**
     * Makes {@code scope} the key's form scope: the mode on the key's own (audited) save, the list
     * by difference, row by row — the same reasons as {@link #write}. Leaving {@code SELECTED}
     * removes the list, so a key switched back to it later starts from what is ticked then.
     */
    void writeFormScope(ApiKey key, IntegrationFormScope scope) {
        key.setFormScope(scope.mode().name());
        apiKeyRepository.save(key);

        Set<Long> wanted = scope.formIds();
        Set<Long> kept = new HashSet<>();
        for (ApiKeyForm row : apiKeyFormRepository.findByApiKeyId(key.getId())) {
            if (wanted.contains(row.getFormDefinitionId())) {
                kept.add(row.getFormDefinitionId());
            } else {
                apiKeyFormRepository.delete(row);
            }
        }
        for (Long formId : wanted) {
            if (!kept.contains(formId)) {
                apiKeyFormRepository.save(new ApiKeyForm(key.getId(), formId));
            }
        }
    }

    private static IntegrationFormScope formScopeOf(ApiKey key, Set<Long> formIds) {
        IntegrationFormScope.Mode mode = IntegrationFormScope.Mode.fromColumn(key.getFormScope());
        return switch (mode) {
            case NONE -> IntegrationFormScope.NONE;
            case ALL -> IntegrationFormScope.ALL;
            case SELECTED -> IntegrationFormScope.selected(formIds);
        };
    }

    private static Set<Long> formIdsOf(List<ApiKeyForm> rows) {
        return rows.stream().map(ApiKeyForm::getFormDefinitionId).collect(Collectors.toSet());
    }

    private static IntegrationKeyScope scopeOf(ApiKey key, Set<Long> categoryIds) {
        return new IntegrationKeyScope(
                categoryIds.isEmpty() ? null : categoryIds,
                IntegrationKeyScope.parseStatusesColumn(key.getScopeStatuses()));
    }

    private static Set<Long> categoryIdsOf(List<ApiKeyCategory> rows) {
        return rows.stream().map(ApiKeyCategory::getCategoryId).collect(Collectors.toSet());
    }
}
