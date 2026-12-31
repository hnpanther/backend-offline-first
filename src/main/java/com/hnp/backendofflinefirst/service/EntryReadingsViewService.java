package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.CorrectableFields;
import com.hnp.backendofflinefirst.domain.FormDataValidationSupport;
import com.hnp.backendofflinefirst.domain.LogSheetEntrySource;
import com.hnp.backendofflinefirst.domain.ReadingDecisionKind;
import com.hnp.backendofflinefirst.entity.Attachment;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.entity.LogSheetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetEntryRevision;
import com.hnp.backendofflinefirst.entity.LogSheetReadingDecision;
import com.hnp.backendofflinefirst.entity.LogSheetVoidSubmission;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRevisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetReadingDecisionRepository;
import com.hnp.backendofflinefirst.repository.LogSheetVoidSubmissionRepository;
import com.hnp.backendofflinefirst.service.LogSheetVoidSubmissionViewService.ComparedField;
import com.hnp.backendofflinefirst.util.LogSheetViewHelper;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What the panel says about a supervisor's decisions on readings (V87): the page of one asset, with the
 * reading that stands and every other one recorded for it, and the marks on the page of its round.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EntryReadingsViewService {

    private final LogSheetReadingDecisionRepository decisionRepository;
    private final LogSheetEntryRevisionRepository revisionRepository;
    private final LogSheetVoidSubmissionRepository submissionRepository;
    private final KeptSubmissionPlanner planner;
    private final LogSheetVoidSubmissionViewService comparison;
    private final RejectedReadings rejectedReadings;
    private final ReferenceLabelService labels;
    private final LogSheetViewHelper roundLabels;

    /**
     * One decision in words.
     *
     * @param removedBy whose reading gave way, or null when none stood
     * @param outcome   what happened to it: «رد شد», «با ثبت … جایگزین شد»
     */
    public record DecisionLine(Long entryId, Long revisionId, ReadingDecisionKind kind, String removedBy,
                               Long removedAt, String outcome, String decidedBy, Long decidedAt, String reason) {
    }

    /**
     * Another reading recorded for the asset, which may be made the one that stands.
     *
     * @param origin    why it does not stand
     * @param fields    only the parameters whose value differs
     * @param unchanged how many are the same
     * @param problem   why it cannot be chosen, or null
     */
    public record Candidate(ReadingDecisionKind action, Long sourceId, String author, Long at, String source,
                            String origin, List<ComparedField> fields, int unchanged, String problem) {
    }

    /** @param rejection the newest decision when the asset is empty because of it, else null */
    public record EntryReadings(boolean standing, DecisionLine rejection, List<Candidate> candidates,
                                List<DecisionLine> decisions, List<FieldDefinition> correctable,
                                List<String> notCorrectable) {
    }

    /**
     * What the round's page shows of its decisions.
     *
     * @param byRevision   the decision that set each earlier reading aside
     * @param latest       the decision each entry's reading still rests on; none once an operator recorded a new one
     * @param rejected     the entries that are empty because of it
     * @param setAside     the readings that gave way, one line per asset: its newest decision. An asset
     *                     whose whole submission gave way is not among them: that submission is kept whole
     * @param takenAssets  how many assets were taken from each kept submission
     */
    public record RoundDecisions(Map<Long, DecisionLine> byRevision, Map<Long, DecisionLine> latest, Set<Long> rejected,
                                 List<DecisionLine> setAside, Map<Long, Integer> takenAssets,
                                 Map<Long, String> nameByEntry) {
        static final RoundDecisions NONE =
                new RoundDecisions(Map.of(), Map.of(), Set.of(), List.of(), Map.of(), Map.of());

        public boolean isEmpty() {
            return latest.isEmpty();
        }

        public int changedCount() {
            return latest.size() - rejected.size();
        }
    }

    /** One query for a round nobody decided anything about. */
    public RoundDecisions ofRound(Long sheetId, List<LogSheetEntry> entries,
                                  Map<Long, List<LogSheetEntryRevision>> revisionsByEntryId,
                                  List<LogSheetVoidSubmission> submissions) {
        List<LogSheetReadingDecision> decisions = decisionRepository.findByLogSheetIdOrderByIdDesc(sheetId);
        if (decisions.isEmpty()) {
            return RoundDecisions.NONE;
        }
        List<DecisionLine> lines = lines(decisions,
                revisionsByEntryId.values().stream().flatMap(List::stream).toList(), submissions);
        Map<Long, DecisionLine> byRevision = new HashMap<>();
        Map<Long, DecisionLine> latest = new LinkedHashMap<>();
        Map<Long, Set<Long>> taken = new HashMap<>();
        Map<Long, Long> wholeAt = submissions.stream().filter(s -> s.getAcceptedAt() != null)
                .collect(Collectors.toMap(LogSheetVoidSubmission::getId, LogSheetVoidSubmission::getAcceptedAt));
        Set<Long> rejected = rejectedReadings.standing(decisions, entries).keySet();
        List<DecisionLine> setAside = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < decisions.size(); i++) {
            DecisionLine line = lines.get(i);
            if (line.revisionId() != null) {
                byRevision.put(line.revisionId(), line);
            }
            Long submission = decisions.get(i).getSourceSubmissionId();
            boolean withItsRound = submission != null && Objects.equals(wholeAt.get(submission), line.decidedAt());
            if (seen.add(line.entryId())) {
                if (line.kind() == ReadingDecisionKind.REJECT ? rejected.contains(line.entryId())
                        : revisionsByEntryId.getOrDefault(line.entryId(), List.of()).stream()
                                .noneMatch(revision -> revision.getSupersededAt() > line.decidedAt())) {
                    latest.put(line.entryId(), line);
                }
                if (line.removedBy() != null && !withItsRound) {
                    setAside.add(line);
                }
            }
            if (submission != null) {
                taken.computeIfAbsent(submission, k -> new HashSet<>()).add(line.entryId());
            }
        }
        return new RoundDecisions(byRevision, latest, rejected,
                setAside, taken.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().size())),
                entries.stream().filter(entry -> entry.getAssetName() != null)
                        .collect(Collectors.toMap(LogSheetEntry::getId, LogSheetEntry::getAssetName)));
    }

    /** The page of one asset: what stands, what else was recorded, and what was decided. */
    public EntryReadings ofEntry(LogSheet sheet, LogSheetEntry entry, List<FieldDefinition> fields,
                                 Map<String, Attachment> files) {
        List<LogSheetEntryRevision> revisions = revisionRepository.findByLogSheetEntryIdOrderByIdAsc(entry.getId());
        List<LogSheetVoidSubmission> submissions = submissionRepository.findByLogSheetId(sheet.getId());
        List<LogSheetReadingDecision> decisions = decisionRepository.findByLogSheetEntryIdOrderByIdDesc(entry.getId());
        List<DecisionLine> lines = lines(decisions, revisions, submissions);
        boolean standing = FormDataValidationSupport.hasMeaningfulFormData(entry.getFormData());
        boolean rejected = !rejectedReadings.standing(decisions, List.of(entry)).isEmpty();
        List<FieldDefinition> correctable = fields.stream().filter(CorrectableFields::isCorrectable).toList();
        return new EntryReadings(standing, rejected ? lines.getFirst() : null,
                candidates(sheet, entry, fields, files, revisions, submissions, lines), lines, correctable,
                fields.stream().filter(f -> !CorrectableFields.isCorrectable(f) && !"calculated".equals(f.getDataType()))
                        .map(FieldDefinition::getLabel).toList());
    }

    /** One reading, whichever of its places it was found in first. */
    private record Same(Map<String, Object> data, Long author, Long at) {
    }

    private List<Candidate> candidates(LogSheet sheet, LogSheetEntry entry, List<FieldDefinition> fields,
                                       Map<String, Attachment> files, List<LogSheetEntryRevision> revisions,
                                       List<LogSheetVoidSubmission> submissions, List<DecisionLine> lines) {
        Map<Long, DecisionLine> byRevision = lines.stream().filter(line -> line.revisionId() != null)
                .collect(Collectors.toMap(DecisionLine::revisionId, line -> line, (a, b) -> a));
        Set<Long> authors = new HashSet<>();
        revisions.forEach(revision -> authors.add(revision.getRecordedByUserId()));
        submissions.forEach(submission -> authors.add(submission.getSubmittedByUserId()));

        record Found(Same reading, ReadingDecisionKind action, Long sourceId, LogSheetEntrySource source,
                     String origin, String problem) {
        }
        List<Found> found = new ArrayList<>();
        for (LogSheetEntryRevision revision : revisions.reversed()) {
            DecisionLine line = byRevision.get(revision.getId());
            found.add(new Found(new Same(revision.getFormData(), revision.getRecordedByUserId(), revision.getRecordedAt()),
                    ReadingDecisionKind.RESTORE, revision.getId(), revision.getEntrySource(),
                    line == null ? "مقدار پیشین؛ بعداً ویرایش شد" : line.outcome(), null));
        }
        for (LogSheetVoidSubmission submission : submissions) {
            KeptSubmissionPlanner.AssetChange change = planner.changeOf(sheet, submission, entry, fields);
            if (change == null || !FormDataValidationSupport.hasMeaningfulFormData(change.next())) {
                continue;
            }
            EntryReadingWriter.Reading reading = KeptPayload.reading(submission, change.element(), change.next());
            authors.add(reading.filledByUserId());
            found.add(new Found(new Same(reading.formData(), reading.filledByUserId(), reading.updatedAt()),
                    ReadingDecisionKind.TAKE, submission.getId(), reading.source(),
                    submission.isDisplaced() ? "از ثبت اصلی پیشین"
                            : "سینک ابطال‌شده: " + roundLabels.voidReasonLabel(submission.getReason()), change.problem()));
        }
        Map<Long, String> names = labels.userDisplayNamesFor(present(authors));
        Set<Same> seen = new LinkedHashSet<>();
        seen.add(new Same(entry.getFormData(), entry.getFilledByUserId(), entry.getUpdatedAt()));
        return found.stream()
                .filter(f -> !(Objects.equals(f.reading().data(), entry.getFormData())
                        && Objects.equals(f.reading().author(), entry.getFilledByUserId())))
                .filter(f -> seen.add(f.reading()))
                .sorted(Comparator.comparing((Found f) -> f.reading().at(), Comparator.nullsFirst(Comparator.naturalOrder())).reversed())
                .map(f -> {
                    List<ComparedField> differing = comparison.differences(entry.getFormData(), f.reading().data(), fields, files);
                    return new Candidate(f.action(), f.sourceId(), nameOf(names, f.reading().author()), f.reading().at(),
                            roundLabels.entrySourceLabel(f.source()), f.origin(), differing,
                            unchanged(entry.getFormData(), f.reading().data()),
                            LogSheetVoidSubmissionViewService.inPersian(f.problem()));
                }).toList();
    }

    private static int unchanged(Map<String, Object> standing, Map<String, Object> other) {
        return standing == null ? 0 : (int) other.entrySet().stream()
                .filter(e -> e.getValue() != null && Objects.equals(e.getValue(), standing.get(e.getKey()))).count();
    }

    private List<DecisionLine> lines(List<LogSheetReadingDecision> decisions, List<LogSheetEntryRevision> revisions,
                                     List<LogSheetVoidSubmission> submissions) {
        Map<Long, LogSheetEntryRevision> revisionById = revisions.stream()
                .collect(Collectors.toMap(LogSheetEntryRevision::getId, r -> r));
        Map<Long, LogSheetVoidSubmission> submissionById = submissions.stream()
                .collect(Collectors.toMap(LogSheetVoidSubmission::getId, s -> s));
        Set<Long> people = new HashSet<>();
        decisions.forEach(decision -> people.add(decision.getDecidedByUserId()));
        revisions.forEach(revision -> people.add(revision.getRecordedByUserId()));
        submissions.forEach(submission -> people.add(submission.getSubmittedByUserId()));
        Map<Long, String> names = decisions.isEmpty() ? Map.of() : labels.userDisplayNamesFor(present(people));
        return decisions.stream().map(decision -> {
            LogSheetEntryRevision removed = decision.getRemovedRevisionId() == null ? null
                    : revisionById.get(decision.getRemovedRevisionId());
            String verb = removed == null ? "معتبر شد" : "جایگزین شد";
            String prefix = removed == null ? "" : "با ";
            String outcome = switch (decision.getKind()) {
                case REJECT -> "رد شد";
                case CORRECT -> removed == null ? "مقدار سرپرست ثبت شد" : "با مقدار اصلاح‌شدهٔ سرپرست جایگزین شد";
                case RESTORE -> {
                    LogSheetEntryRevision source = revisionById.get(decision.getSourceRevisionId());
                    yield prefix + "ثبت پیشین " + nameOf(names, source == null ? null : source.getRecordedByUserId()) + " " + verb;
                }
                case TAKE -> {
                    LogSheetVoidSubmission source = submissionById.get(decision.getSourceSubmissionId());
                    yield prefix + "ثبت " + nameOf(names, source == null ? null : source.getSubmittedByUserId()) + " " + verb;
                }
            };
            return new DecisionLine(decision.getLogSheetEntryId(), decision.getRemovedRevisionId(), decision.getKind(),
                    removed == null ? null : nameOf(names, removed.getRecordedByUserId()),
                    removed == null ? null : removed.getRecordedAt(), outcome,
                    nameOf(names, decision.getDecidedByUserId()), decision.getDecidedAt(), decision.getReason());
        }).toList();
    }

    private static String nameOf(Map<Long, String> names, Long userId) {
        String name = userId == null ? null : names.get(userId);
        return name == null ? "نامشخص" : name;
    }

    private static List<Long> present(Collection<Long> ids) {
        return ids.stream().filter(Objects::nonNull).toList();
    }
}
