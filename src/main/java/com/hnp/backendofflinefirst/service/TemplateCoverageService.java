package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetSelectionMode;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.LogSheetTemplate;
import com.hnp.backendofflinefirst.entity.LogSheetTemplateAsset;
import com.hnp.backendofflinefirst.entity.LogSheetTemplateAssetId;
import com.hnp.backendofflinefirst.logging.BusinessEventLogger;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository.RetiredMember;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Inactive equipment on hand-picked templates (issue R-88, roadmap §37). A generated round leaves an
 * inactive asset out on purpose and keeps its row, so reactivating brings it back; but the round then
 * looks complete without it, and an asset installed in its place is in no round at all. This says so
 * before the asset is made inactive and wherever a template is listed, and puts the new asset in the
 * old one's row when a person confirms it. Never by itself: a position may be out of service on purpose.
 */
@Service
@RequiredArgsConstructor
public class TemplateCoverageService {

    private final LogSheetTemplateAssetRepository members;
    private final LogSheetTemplateRepository templates;
    private final AssetEntryRepository assets;
    private final LogSheetTemplateService templateService;
    private final BusinessEventLogger businessEventLogger;

    /** Active hand-picked templates that name an asset: those this user may see, and how many more there are. */
    public record Holders(List<LogSheetTemplate> visible, int hidden) {
        public boolean isEmpty() {
            return visible.isEmpty() && hidden == 0;
        }
    }

    /**
     * One inactive asset of a template's list and the active one at the same position, if there is one.
     *
     * @param replacement       the active asset of the same sub-function; at most one can be active there
     * @param replacementListed it is already on the list, so nothing is missing from the round
     * @param otherClass        it is of another class, so the round will ask it other questions
     * @param ownRule           the template has a parameter rule for the retired asset alone, which stays behind
     */
    public record Gap(RetiredMember retired, AssetEntry replacement, boolean replacementListed, boolean otherClass,
                      boolean ownRule) {
        public boolean replaceable() {
            return replacement != null && !replacementListed;
        }
    }

    @Transactional(readOnly = true)
    public Holders holdersOf(Long assetId) {
        List<LogSheetTemplate> all = templates.findActiveExplicitHolding(assetId);
        List<LogSheetTemplate> visible = all.stream().filter(templateService::canView).toList();
        return new Holders(visible, all.size() - visible.size());
    }

    /** The inactive assets on the lists of these templates, by template; one query for a page. */
    @Transactional(readOnly = true)
    public Map<Long, List<RetiredMember>> retiredByTemplate(Collection<Long> templateIds) {
        return templateIds.isEmpty() ? Map.of()
                : members.findRetired(templateIds).stream().collect(Collectors.groupingBy(RetiredMember::getTemplateId));
    }

    @Transactional(readOnly = true)
    public List<Gap> gapsOf(LogSheetTemplate template) {
        List<RetiredMember> retired = members.findRetired(List.of(template.getId()));
        if (retired.isEmpty()) {
            return List.of();
        }
        Set<Long> positions = retired.stream().map(RetiredMember::getSubFunctionId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, AssetEntry> activeAt = positions.isEmpty() ? Map.of()
                : assets.findBySubFunctionIdInAndActiveTrue(positions).stream()
                        .collect(Collectors.toMap(AssetEntry::getSubFunctionId, Function.identity()));
        Set<Long> listed = new HashSet<>(members.findAssetIdsByTemplateId(template.getId()));
        return retired.stream().map(member -> {
            AssetEntry now = member.getSubFunctionId() == null ? null : activeAt.get(member.getSubFunctionId());
            return new Gap(member, now, now != null && listed.contains(now.getId()),
                    now != null && !Objects.equals(now.getClassId(), member.getClassId()),
                    template.getParameterRules() != null && template.getParameterRules().assets().containsKey(member.getAssetId()));
        }).toList();
    }

    /**
     * Puts the active asset of the same position in the retired one's row of the list. The next round has
     * it; rounds already issued keep what they were issued with.
     *
     * @param replacementId the asset the person saw and confirmed; refused when it is no longer the one there
     */
    @Transactional
    public void replace(Long templateId, Long retiredId, Long replacementId) {
        templates.lockForParameterEdit(templateId);
        LogSheetTemplate template = templateService.requireVisible(templateId);
        templateService.assertCanEditOrDelete(template);
        if (template.getAssetSelectionMode() != AssetSelectionMode.EXPLICIT) {
            throw new IllegalArgumentException("This template has no hand-picked asset list.");
        }
        Gap gap = gapsOf(template).stream().filter(g -> g.retired().getAssetId().equals(retiredId)).findFirst()
                .orElseThrow(() -> new IllegalStateException("This asset is no longer an inactive member of the template."));
        if (!gap.replaceable() || !gap.replacement().getId().equals(replacementId)) {
            throw new IllegalStateException("The active asset at this position has changed. Open the page again.");
        }
        templateService.requireSelectable(template, replacementId);

        members.deleteById(new LogSheetTemplateAssetId(templateId, retiredId));
        LogSheetTemplateAsset row = new LogSheetTemplateAsset();
        row.setTemplateId(templateId);
        row.setAssetId(replacementId);
        members.save(row);
        template.setUpdatedAt(System.currentTimeMillis());
        templates.save(template);
        businessEventLogger.templateAssetReplaced(templateId, retiredId, replacementId);
    }
}
