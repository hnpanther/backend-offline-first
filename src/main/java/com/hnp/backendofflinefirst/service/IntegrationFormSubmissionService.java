package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.IntegrationCursor;
import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.domain.IntegrationFormQuery;
import com.hnp.backendofflinefirst.domain.IntegrationFormScope;
import com.hnp.backendofflinefirst.domain.IntegrationKeyScope;
import com.hnp.backendofflinefirst.domain.LineGroups;
import com.hnp.backendofflinefirst.domain.SignatureValues;
import com.hnp.backendofflinefirst.dto.integration.IntegrationFormSubmissionDetail;
import com.hnp.backendofflinefirst.dto.integration.IntegrationFormSubmissionSummary;
import com.hnp.backendofflinefirst.dto.integration.IntegrationLogSheetDetail;
import com.hnp.backendofflinefirst.dto.integration.IntegrationPage;
import com.hnp.backendofflinefirst.dto.integration.IntegrationReferences;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.FormDefinition;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.FormSubmissionActionLog;
import com.hnp.backendofflinefirst.entity.OperationalUnit;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.AttachmentRepository;
import com.hnp.backendofflinefirst.repository.FormDefinitionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionActionLogRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.repository.FormSubmissionRevisionRepository;
import com.hnp.backendofflinefirst.repository.OperationalUnitRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finished form filings for the integration API (V68, roadmap §68).
 *
 * <h2>What is published, and what never is</h2>
 *
 * <p>Only SUBMITTED, APPROVED and VOIDED filings, and only those of a form the calling key may
 * read ({@link IntegrationFormScope}). A draft — including a filing reopened for correction, which
 * is a draft again until it is submitted — is never published, by the list or by id: it is somebody's
 * unfinished work. The status condition is written into every query below, never left to a caller.
 *
 * <h2>How a page is read</h2>
 *
 * <p>Two statements decide the page — its ids in order, and the count — on one of V68's or V51's
 * indexes, depending on the window. Everything else is fetched for that page only, one statement
 * per kind (filings, forms, units, people, attachment counts), so a page costs the same whatever
 * its size. The asset condition is a {@code jsonb_path_exists} over the answers of the filings
 * already inside the window; it is not indexed, and {@code docs/performance.md} says what it costs.
 */
@Service
@RequiredArgsConstructor
public class IntegrationFormSubmissionService {

    /**
     * Matches a filing whose answers name one of {@code $ids} as an equipment — in a top-level
     * asset field, an asset field inside a line, or the asset of an asset-parameter line group,
     * which is itself a top-level asset field. {@code .**} is the one path that covers all three,
     * and nothing else in a filing's answers carries an {@code assetId} member.
     */
    private static final String ASSET_PATH = "lax $.** ? (@.assetId == $ids[*])";

    private final NamedParameterJdbcTemplate jdbc;
    private final FormSubmissionRepository submissionRepository;
    private final FormDefinitionRepository formDefinitionRepository;
    private final OperationalUnitRepository unitRepository;
    private final UserRepository userRepository;
    private final AttachmentRepository attachmentRepository;
    private final FormSubmissionActionLogRepository actionLogRepository;
    private final FormSubmissionRevisionRepository revisionRepository;
    private final SignatureVerificationService signatureVerificationService;

    /**
     * One page of finished filings, as the calling key may read them.
     *
     * @throws IntegrationKeyScope.IntegrationScopeException when the key may read no form at all
     */
    @Transactional(readOnly = true)
    public IntegrationPage<IntegrationFormSubmissionSummary> search(IntegrationFormQuery query,
                                                                    IntegrationFormScope scope) {
        requireFormAccess(scope);
        PageRequest pageRequest = PageRequest.of(query.page(), query.size());
        Set<Long> formIds = effectiveFormIds(query, scope);
        if (formIds != null && formIds.isEmpty()) {
            // Nothing can match: a form outside the scope, an unknown code, or a SELECTED key whose
            // list is empty. Answered without a query — an empty set is one step from «no filter».
            return IntegrationPage.of(Page.<FormSubmission>empty(pageRequest), filing -> null, filing -> null);
        }

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("statuses", query.statuses().stream().map(Enum::name).sorted().toList())
                .addValue("from", query.fromEpochMillis())
                .addValue("to", query.toEpochMillis())
                .addValue("afterId", query.afterId());
        String column = "s." + query.window().column();
        StringBuilder where = new StringBuilder(" WHERE s.status IN (:statuses)")
                .append(" AND ").append(column).append(" >= :from AND ").append(column).append(" < :to")
                .append(" AND (").append(column).append(" > :from OR s.id > :afterId)");
        if (formIds != null) {
            where.append(" AND s.form_definition_id IN (:formIds)");
            params.addValue("formIds", formIds);
        }
        if (query.unitIds() != null) {
            where.append(" AND s.subject_unit_id IN (:unitIds)");
            params.addValue("unitIds", query.unitIds());
        }
        if (query.assetIds() != null) {
            where.append(" AND jsonb_path_exists(s.form_data, CAST(:assetPath AS jsonpath),"
                    + " jsonb_build_object('ids', CAST(:assetIds AS jsonb)))");
            params.addValue("assetPath", ASSET_PATH);
            params.addValue("assetIds", query.assetIds().stream().sorted()
                    .map(String::valueOf).collect(Collectors.joining(",", "[", "]")));
        }

        long total = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM form_submissions s" + where, params, Long.class));
        List<IntegrationCursor> rows = total == 0 || pageRequest.getOffset() >= total ? List.of()
                : jdbc.query("SELECT s.id, " + column + " AS instant FROM form_submissions s" + where
                        // The same column as the window, then the id: a total order, so a filing
                        // that does not change meanwhile is on exactly one page.
                        + " ORDER BY " + column + " ASC, s.id ASC LIMIT :limit OFFSET :offset",
                params.addValue("limit", pageRequest.getPageSize())
                        .addValue("offset", pageRequest.getOffset()),
                (rs, i) -> new IntegrationCursor(query.window().name(), rs.getLong("instant"), rs.getLong("id")));
        List<Long> ids = rows.stream().map(IntegrationCursor::id).toList();

        Map<Long, FormSubmission> byId = submissionRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(FormSubmission::getId, Function.identity()));
        List<FormSubmission> filings = ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        Lookups lookups = lookupsFor(filings);
        Map<Long, Integer> attachmentCounts = attachmentCounts(ids);
        Page<FormSubmission> page = new PageImpl<>(filings, pageRequest, total);
        return IntegrationPage.of(page, filing -> toSummary(filing, lookups,
                attachmentCounts.getOrDefault(filing.getId(), 0)),
                // The instant the page was read at, not the filing's own by now.
                filing -> rows.getLast().encode());
    }

    /**
     * @return empty when no finished filing carries that id, when one does but is a draft, and when
     *         its form is outside the key's scope — three answers deliberately indistinguishable
     * @throws IntegrationKeyScope.IntegrationScopeException when the key may read no form at all
     */
    @Transactional(readOnly = true)
    public Optional<IntegrationFormSubmissionDetail> findDetail(Long id, IntegrationFormScope scope) {
        requireFormAccess(scope);
        if (id == null) {
            return Optional.empty();
        }
        return submissionRepository.findById(id)
                .filter(filing -> filing.getStatus() != null
                        && IntegrationFormQuery.EXPOSABLE_STATUSES.contains(filing.getStatus()))
                .filter(filing -> scope.allows(filing.getFormDefinitionId()))
                .map(this::toDetail);
    }

    /** The one answer a key with no form access gets, before anything about the plant is read. */
    private static void requireFormAccess(IntegrationFormScope scope) {
        if (scope == null || !scope.readsForms()) {
            throw new IntegrationKeyScope.IntegrationScopeException(
                    "This API key may not read form filings. An administrator grants it on the key's page.");
        }
    }

    /**
     * The forms a query may read: the key's list, narrowed by {@code formId} and by {@code formCode}.
     * Each narrows, none widens. {@code null} means every form.
     */
    private Set<Long> effectiveFormIds(IntegrationFormQuery query, IntegrationFormScope scope) {
        Set<Long> allowed = scope.restriction();
        if (query.formIds() != null) {
            allowed = intersect(allowed, query.formIds());
        }
        if (query.formCodes() != null) {
            Set<Long> byCode = new HashSet<>();
            for (String code : query.formCodes()) {
                formDefinitionRepository.findByCodeIgnoreCase(code).ifPresent(form -> byCode.add(form.getId()));
            }
            allowed = intersect(allowed, byCode);
        }
        return allowed;
    }

    private static Set<Long> intersect(Set<Long> current, Set<Long> narrowing) {
        if (current == null) {
            return Set.copyOf(narrowing);
        }
        Set<Long> out = new HashSet<>(current);
        out.retainAll(narrowing);
        return out;
    }

    // ── Shaping ──────────────────────────────────────────────────────────────

    private IntegrationFormSubmissionSummary toSummary(FormSubmission filing, Lookups lookups, int attachmentCount) {
        FormDefinition form = lookups.forms().get(filing.getFormDefinitionId());
        return new IntegrationFormSubmissionSummary(
                filing.getId(),
                filing.getStatus().name(),
                form == null
                        ? new IntegrationReferences.Form(filing.getFormDefinitionId(), null, null)
                        : new IntegrationReferences.Form(form.getId(), form.getCode(), form.getTitle()),
                unitOf(filing.getSubjectUnitId(), lookups.units()),
                personOf(filing.getReportedByUserId(), lookups.users()),
                personOf(filing.getLastSavedByUserId(), lookups.users()),
                filing.getStatus() == FormSubmissionStatus.APPROVED
                        ? personOf(filing.getApprovedByUserId(), lookups.users()) : null,
                filing.getSource() == null ? null : filing.getSource().name(),
                iso(filing.getSubmittedAt()),
                filing.getStatus() == FormSubmissionStatus.APPROVED ? iso(filing.getApprovedAt()) : null,
                iso(filing.getUpdatedAt()),
                iso(filing.getDeviceTimeAt()),
                attachmentCount,
                com.hnp.backendofflinefirst.domain.FormApprovalPolicy.ofSubmission(filing).name(),
                filing.getVerificationNumber(),
                filing.getVerificationValidFrom() == null ? null : iso(filing.getVerificationValidFrom()),
                filing.getVerificationValidUntil() == null ? null : iso(filing.getVerificationValidUntil()),
                filing.getFollowUpUnitId() == null ? null : unitOf(filing.getFollowUpUnitId(), lookups.units()));
    }

    private static IntegrationReferences.Unit unitOf(Long id, Map<Long, OperationalUnit> units) {
        OperationalUnit unit = units.get(id);
        return unit == null ? new IntegrationReferences.Unit(id, null, null)
                : new IntegrationReferences.Unit(unit.getId(), unit.getCode(), unit.getName());
    }

    private IntegrationFormSubmissionDetail toDetail(FormSubmission filing) {
        List<FormSubmissionActionLog> actions = new ArrayList<>(
                actionLogRepository.findByFormSubmissionIdOrderByRecordedAtDesc(filing.getId()));
        actions.sort(Comparator.comparing(FormSubmissionActionLog::getRecordedAt,
                Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(FormSubmissionActionLog::getId));

        Set<Long> userIds = new HashSet<>();
        actions.forEach(action -> addIfPresent(userIds, action.getActorUserId()));
        addSigners(userIds, filing.getFormData());
        Lookups lookups = lookupsFor(List.of(filing), userIds);

        // The record as it stands: a void's evidence is not part of it.
        List<Attachment> attachments = attachmentRepository.findByFormSubmissionIdOrderByUploadedAtAsc(filing.getId())
                .stream().filter(Attachment::isLive).toList();
        Map<String, Attachment> attachmentsById = attachments.stream()
                .collect(Collectors.toMap(Attachment::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        List<FieldDefinitionSnapshot> snapshot = snapshotOf(filing);
        List<IntegrationFormSubmissionDetail.Field> fields = snapshot.stream().map(IntegrationFormSubmissionService::toField).toList();
        List<IntegrationLogSheetDetail.Value> values = valuesOf(filing, snapshot, attachmentsById, lookups.users());

        return new IntegrationFormSubmissionDetail(
                toSummary(filing, lookups, attachments.size()),
                fields,
                values,
                actions.stream().map(action -> new IntegrationFormSubmissionDetail.Action(
                        action.getAction() == null ? null : action.getAction().name(),
                        iso(action.getActionAt() != null ? action.getActionAt() : action.getRecordedAt()),
                        personOf(action.getActorUserId(), lookups.users()),
                        action.getSource() == null ? null : action.getSource().name(),
                        action.getComment())).toList(),
                (int) revisionRepository.countByFormSubmissionId(filing.getId()));
    }

    private static List<FieldDefinitionSnapshot> snapshotOf(FormSubmission filing) {
        List<FieldDefinitionSnapshot> snapshot = filing.getFieldDefinitionsSnapshot();
        if (snapshot == null) {
            return List.of();
        }
        List<FieldDefinitionSnapshot> ordered = new ArrayList<>(snapshot);
        ordered.sort(FieldDefinitionSnapshot.displayOrder());
        return ordered;
    }

    private static IntegrationFormSubmissionDetail.Field toField(FieldDefinitionSnapshot field) {
        List<IntegrationFormSubmissionDetail.Column> columns = LineGroups.isLines(field.getDataType())
                ? LineGroups.columns(field.getValidation()).stream()
                        .map(c -> new IntegrationFormSubmissionDetail.Column(c.key(), c.label(), c.dataType(), c.required()))
                        .toList()
                : List.of();
        return new IntegrationFormSubmissionDetail.Field(field.getKey(), field.getLabel(), field.getDataType(),
                field.getUnit(), field.isRequired(), field.getOrder(), columns);
    }

    /**
     * One value per frozen field, in field order — the schema drives the loop, never the stored map,
     * for the reasons the log-sheet side gives: an unanswered field is information, and a stray key
     * in {@code form_data} must not be published unlabelled.
     *
     * <p>A {@code lines} value is published as stored — the list of row objects — with the metadata
     * of every attachment any of its cells names collected into {@code attachments}, so a photo taken
     * on a line is as visible as one taken on a field. A top-level attachment field carries
     * {@code value = null} and its metadata, exactly as on a log sheet.
     */
    private List<IntegrationLogSheetDetail.Value> valuesOf(FormSubmission filing,
                                                           List<FieldDefinitionSnapshot> snapshot,
                                                           Map<String, Attachment> attachmentsById,
                                                           Map<Long, User> users) {
        Map<String, Object> formData = filing.getFormData() == null ? Map.of() : filing.getFormData();
        List<FieldDefinition> definitions = null;
        List<IntegrationLogSheetDetail.Value> values = new ArrayList<>();
        for (FieldDefinitionSnapshot field : snapshot) {
            Object raw = formData.get(field.getKey());
            if (LineGroups.isLines(field.getDataType())) {
                values.add(new IntegrationLogSheetDetail.Value(field.getKey(), field.getLabel(), field.getUnit(),
                        field.getDataType(), raw, lineAttachments(raw, attachmentsById, ownerPath(filing))));
                continue;
            }
            List<IntegrationLogSheetDetail.Attachment> refs = attachmentsFor(raw, attachmentsById, ownerPath(filing));
            if (SignatureValues.isSignatureField(field.getDataType())) {
                if (definitions == null && raw != null) {
                    definitions = FieldDefinitionSnapshot.toFieldDefinitions(snapshot);
                }
                values.add(new IntegrationLogSheetDetail.Value(field.getKey(), field.getLabel(), field.getUnit(),
                        field.getDataType(), signatureOf(raw, formData, definitions, users), refs));
                continue;
            }
            values.add(new IntegrationLogSheetDetail.Value(field.getKey(), field.getLabel(), field.getUnit(),
                    field.getDataType(), refs.isEmpty() ? raw : null, refs));
        }
        return values;
    }

    /**
     * {@code {signedBy, signedAt, scope, state}}, judged by the one verifier the panel uses. A form
     * has no round, so a signature taken over a round reads {@code UNVERIFIED}; one taken over the
     * form is checked against the answers as they are now.
     */
    private Map<String, Object> signatureOf(Object raw, Map<String, Object> formData,
                                            List<FieldDefinition> definitions, Map<Long, User> users) {
        if (raw == null || AttachmentReferences.idsOf(raw).isEmpty()) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("signedBy", personOf(SignatureValues.signedByUserId(raw), users));
        out.put("signedAt", iso(SignatureValues.signedAt(raw)));
        out.put("scope", SignatureValues.scopeOf(raw).name());
        out.put("state", signatureVerificationService.verify(null, raw, formData,
                definitions == null ? List.of() : definitions).name());
        return out;
    }

    private static String ownerPath(FormSubmission filing) {
        return "/integration/v1/form-submissions/" + filing.getId();
    }

    private static List<IntegrationLogSheetDetail.Attachment> lineAttachments(Object rawRows,
                                                                              Map<String, Attachment> attachmentsById,
                                                                              String ownerPath) {
        if (!(rawRows instanceof List<?> rows)) {
            return List.of();
        }
        List<IntegrationLogSheetDetail.Attachment> out = new ArrayList<>();
        for (Object row : rows) {
            if (row instanceof Map<?, ?> cells) {
                for (Object cell : cells.values()) {
                    out.addAll(attachmentsFor(cell, attachmentsById, ownerPath));
                }
            }
        }
        return out;
    }

    private static List<IntegrationLogSheetDetail.Attachment> attachmentsFor(Object rawValue,
                                                                             Map<String, Attachment> attachmentsById,
                                                                             String ownerPath) {
        if (!AttachmentReferences.looksLikeAttachmentValue(rawValue)) {
            return List.of();
        }
        List<IntegrationLogSheetDetail.Attachment> out = new ArrayList<>();
        for (String id : AttachmentReferences.idsOf(rawValue)) {
            Attachment attachment = attachmentsById.get(id);
            if (attachment == null) {
                // Named by the answer but not live: reported as existing-but-unresolvable rather
                // than dropped, so the consumer is not told no photo was ever taken.
                out.add(IntegrationLogSheetDetail.Attachment.unresolved(id));
                continue;
            }
            out.add(IntegrationLogSheetDetail.Attachment.of(attachment, iso(attachment.getUploadedAt()), ownerPath));
        }
        return out;
    }

    // ── Batched lookups ──────────────────────────────────────────────────────

    private record Lookups(Map<Long, FormDefinition> forms, Map<Long, OperationalUnit> units, Map<Long, User> users) {
    }

    private Lookups lookupsFor(Collection<FormSubmission> filings) {
        return lookupsFor(filings, Set.of());
    }

    private Lookups lookupsFor(Collection<FormSubmission> filings, Set<Long> extraUserIds) {
        Set<Long> formIds = new HashSet<>();
        Set<Long> unitIds = new HashSet<>();
        Set<Long> userIds = new HashSet<>(extraUserIds);
        for (FormSubmission filing : filings) {
            addIfPresent(formIds, filing.getFormDefinitionId());
            addIfPresent(unitIds, filing.getSubjectUnitId());
            addIfPresent(unitIds, filing.getFollowUpUnitId());
            addIfPresent(userIds, filing.getReportedByUserId());
            addIfPresent(userIds, filing.getLastSavedByUserId());
            addIfPresent(userIds, filing.getApprovedByUserId());
        }
        return new Lookups(
                byId(formIds, formDefinitionRepository::findAllById, FormDefinition::getId),
                byId(unitIds, unitRepository::findAllById, OperationalUnit::getId),
                byId(userIds, userRepository::findAllById, User::getId));
    }

    /** Live attachments per filing on this page — one grouped statement. */
    private Map<Long, Integer> attachmentCounts(List<Long> filingIds) {
        if (filingIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> out = new HashMap<>();
        jdbc.query("""
                SELECT form_submission_id, count(*) AS n FROM attachments
                WHERE form_submission_id IN (:ids) AND void_submission_id IS NULL
                GROUP BY form_submission_id
                """, new MapSqlParameterSource("ids", filingIds),
                rs -> {
                    out.put(rs.getLong("form_submission_id"), rs.getInt("n"));
                });
        return out;
    }

    private static <T> Map<Long, T> byId(Set<Long> ids, Function<Set<Long>, List<T>> load, Function<T, Long> idOf) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return load.apply(ids).stream().collect(Collectors.toMap(idOf, Function.identity(), (a, b) -> a));
    }

    private static void addSigners(Set<Long> userIds, Map<String, Object> formData) {
        if (formData == null) {
            return;
        }
        for (Object value : formData.values()) {
            if (SignatureValues.isSignatureValue(value)) {
                addIfPresent(userIds, SignatureValues.signedByUserId(value));
            }
        }
    }

    private static void addIfPresent(Set<Long> ids, Long id) {
        if (id != null) {
            ids.add(id);
        }
    }

    private static IntegrationReferences.Person personOf(Long userId, Map<Long, User> users) {
        if (userId == null) {
            return null;
        }
        User user = users.get(userId);
        // A deleted user leaves the id behind; a record with no name says the record is incomplete.
        return user == null
                ? new IntegrationReferences.Person(null, null, null)
                : new IntegrationReferences.Person(user.getUsername(), user.getFullName(), user.getPersonnelCode());
    }

    private static String iso(Long epochMillis) {
        return epochMillis == null ? null : DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMillis));
    }
}
