package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.FieldDefinitionSnapshot;
import com.hnp.backendofflinefirst.domain.FormLayout;
import com.hnp.backendofflinefirst.domain.RoundLayout;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.repository.InstructionBlockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only texts placed among fields. Retiring one hides it from the next filing or the next
 * round; a filing or a round that already froze the text keeps its own copy.
 */
@Service
@RequiredArgsConstructor
public class InstructionBlockService {

    private final InstructionBlockRepository blocks;
    private final FormDefinitionService forms;

    @Transactional(readOnly = true)
    public List<InstructionBlock> activeForForm(Long formId) {
        return active(InstructionBlock.OWNER_FORM, formId);
    }

    @Transactional(readOnly = true)
    public List<InstructionBlock> active(String ownerType, Long ownerId) {
        return blocks.findByOwnerTypeAndOwnerIdAndRetiredFalseOrderBySortOrderAscIdAsc(ownerType, ownerId);
    }

    @Transactional(readOnly = true)
    public boolean formHasInstruction(Long formId) {
        return blocks.existsByOwnerTypeAndOwnerIdAndRetiredFalse(InstructionBlock.OWNER_FORM, formId);
    }

    @Transactional(readOnly = true)
    public List<FormLayout.Item> layoutFor(Long formId, List<FieldDefinitionSnapshot> fields) {
        return FormLayout.compose(fields, activeForForm(formId));
    }

    /**
     * The layout a round shows. A template-raised round uses only what was frozen at generation.
     * A custom sheet that has not been answered yet still resolves its own questions live, because
     * those questions do not exist when the sheet is created.
     */
    @Transactional(readOnly = true)
    public RoundLayout present(LogSheet sheet, List<FieldDefinition> liveQuestions) {
        RoundLayout layout = copy(sheet == null ? null : sheet.getLayoutSnapshot());
        boolean customStillOpen = sheet != null
                && sheet.getTemplateId() == null
                && sheet.getSheetFieldDefinitionsSnapshot() == null
                && sheet.getId() != null;
        if (customStillOpen) {
            List<FieldDefinitionSnapshot> snapshots = liveQuestions == null
                    ? List.of()
                    : liveQuestions.stream().map(FieldDefinitionSnapshot::from).toList();
            layout.setQuestions(FormLayout.stored(FormLayout.compose(
                    snapshots, active(InstructionBlock.OWNER_LOG_SHEET, sheet.getId()))));
        }
        return layout.hasInstruction() ? layout : null;
    }

    /**
     * Class texts, asset texts, and the questions of a template, captured when the round is raised.
     * Returns null when none of them has an instruction.
     */
    @Transactional(readOnly = true)
    public RoundLayout freezeForRound(String questionOwnerType, Long questionOwnerId,
                                      List<FieldDefinitionSnapshot> questions,
                                      List<FieldDefinitionSnapshot> classFields,
                                      List<AssetEntry> assets) {
        List<InstructionBlock> questionBlocks = questionOwnerId == null || questionOwnerType == null
                ? List.of()
                : active(questionOwnerType, questionOwnerId);
        Set<Long> classIds = new LinkedHashSet<>();
        Set<Long> assetIds = new LinkedHashSet<>();
        if (classFields != null) {
            for (FieldDefinitionSnapshot field : classFields) {
                if (field != null && field.getClassId() != null) {
                    classIds.add(field.getClassId());
                }
            }
        }
        if (assets != null) {
            for (AssetEntry asset : assets) {
                if (asset == null || asset.getId() == null) {
                    continue;
                }
                assetIds.add(asset.getId());
                if (asset.getClassId() != null) {
                    classIds.add(asset.getClassId());
                }
            }
        }
        Map<Long, List<InstructionBlock>> byClass = group(InstructionBlock.OWNER_CLASS, classIds);
        Map<Long, List<InstructionBlock>> byAsset = group(InstructionBlock.OWNER_ASSET, assetIds);
        RoundLayout layout = new RoundLayout();
        layout.setQuestions(FormLayout.stored(FormLayout.compose(questions, questionBlocks)));
        Map<String, List<FormLayout.Item>> classes = new LinkedHashMap<>();
        for (Long classId : classIds) {
            List<FormLayout.Item> composed = FormLayout.stored(FormLayout.compose(
                    fieldsOf(classFields, classId), byClass.getOrDefault(classId, List.of())));
            if (composed != null) {
                classes.put(Long.toString(classId), composed);
            }
        }
        Map<String, List<FormLayout.Item>> assetLayouts = new LinkedHashMap<>();
        if (assets != null) {
            for (AssetEntry asset : assets) {
                if (asset == null || asset.getId() == null) {
                    continue;
                }
                List<InstructionBlock> own = byAsset.getOrDefault(asset.getId(), List.of());
                if (own.isEmpty()) {
                    continue;
                }
                List<InstructionBlock> combined = new ArrayList<>(
                        byClass.getOrDefault(asset.getClassId(), List.of()));
                combined.addAll(own);
                List<FormLayout.Item> composed = FormLayout.stored(FormLayout.compose(
                        fieldsOf(classFields, asset.getClassId()), combined));
                if (composed != null) {
                    assetLayouts.put(Long.toString(asset.getId()), composed);
                }
            }
        }
        if (!classes.isEmpty()) {
            layout.setClasses(classes);
        }
        if (!assetLayouts.isEmpty()) {
            layout.setAssets(assetLayouts);
        }
        return layout.hasInstruction() ? layout : null;
    }

    /** Writes the custom sheet's question texts into the snapshot the first answer freezes. */
    @Transactional
    public void freezeQuestionsOnto(LogSheet sheet, List<FieldDefinitionSnapshot> questions) {
        if (sheet == null || sheet.getId() == null) {
            return;
        }
        List<FormLayout.Item> laid = FormLayout.stored(FormLayout.compose(
                questions, active(InstructionBlock.OWNER_LOG_SHEET, sheet.getId())));
        if (laid == null) {
            return;
        }
        RoundLayout layout = sheet.getLayoutSnapshot();
        if (layout == null) {
            layout = new RoundLayout();
            sheet.setLayoutSnapshot(layout);
        }
        layout.setQuestions(laid);
    }

    @Transactional
    public void deleteFor(String ownerType, Long ownerId) {
        if (ownerType == null || ownerId == null) {
            return;
        }
        blocks.deleteByOwnerTypeAndOwnerId(ownerType, ownerId);
    }

    @Transactional
    public InstructionBlock add(Long formId, String body, Integer order) {
        forms.require(formId);
        return addOwned(InstructionBlock.OWNER_FORM, formId, body, order);
    }

    @Transactional
    public InstructionBlock addOwned(String ownerType, Long ownerId, String body, Integer order) {
        if (blocks.countByOwnerTypeAndOwnerIdAndRetiredFalse(ownerType, ownerId) >= FormLayout.MAX_BLOCKS) {
            throw new IllegalArgumentException(capMessage(ownerType));
        }
        long now = System.currentTimeMillis();
        InstructionBlock block = new InstructionBlock();
        block.setOwnerType(ownerType);
        block.setOwnerId(ownerId);
        block.setBody(FormLayout.requireBody(body));
        block.setSortOrder(order != null ? order : nextOrder(ownerType, ownerId));
        block.setRetired(false);
        block.setCreatedAt(now);
        block.setUpdatedAt(now);
        return blocks.save(block);
    }

    @Transactional
    public InstructionBlock update(Long formId, Long blockId, String body, Integer order) {
        return updateOwned(InstructionBlock.OWNER_FORM, formId, blockId, body, order);
    }

    @Transactional
    public InstructionBlock updateOwned(String ownerType, Long ownerId, Long blockId, String body, Integer order) {
        InstructionBlock block = require(ownerType, ownerId, blockId);
        block.setBody(FormLayout.requireBody(body));
        if (order != null) {
            block.setSortOrder(order);
        }
        block.setUpdatedAt(System.currentTimeMillis());
        return blocks.save(block);
    }

    @Transactional
    public void retire(Long formId, Long blockId) {
        retireOwned(InstructionBlock.OWNER_FORM, formId, blockId);
    }

    @Transactional
    public void retireOwned(String ownerType, Long ownerId, Long blockId) {
        InstructionBlock block = require(ownerType, ownerId, blockId);
        block.setRetired(true);
        block.setUpdatedAt(System.currentTimeMillis());
        blocks.save(block);
    }

    private InstructionBlock require(String ownerType, Long ownerId, Long blockId) {
        return blocks.findByIdAndOwnerTypeAndOwnerId(blockId, ownerType, ownerId)
                .filter(block -> !block.isRetired())
                .orElseThrow(() -> new IllegalArgumentException("Instruction was not found."));
    }

    private int nextOrder(String ownerType, Long ownerId) {
        return blocks.findFirstByOwnerTypeAndOwnerIdAndRetiredFalseOrderBySortOrderDesc(ownerType, ownerId)
                .map(block -> block.getSortOrder() + 1)
                .orElse(1);
    }

    private Map<Long, List<InstructionBlock>> group(String ownerType, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<InstructionBlock>> grouped = new LinkedHashMap<>();
        for (InstructionBlock block : blocks.findByOwnerTypeAndOwnerIdInAndRetiredFalseOrderBySortOrderAscIdAsc(
                ownerType, ids)) {
            grouped.computeIfAbsent(block.getOwnerId(), id -> new ArrayList<>()).add(block);
        }
        return grouped;
    }

    private static List<FieldDefinitionSnapshot> fieldsOf(List<FieldDefinitionSnapshot> fields, Long classId) {
        if (fields == null || classId == null) {
            return List.of();
        }
        return fields.stream().filter(field -> field != null && classId.equals(field.getClassId())).toList();
    }

    private static RoundLayout copy(RoundLayout source) {
        RoundLayout copy = new RoundLayout();
        if (source == null) {
            return copy;
        }
        copy.setQuestions(source.getQuestions());
        if (source.getClasses() != null) {
            copy.setClasses(new LinkedHashMap<>(source.getClasses()));
        }
        if (source.getAssets() != null) {
            copy.setAssets(new LinkedHashMap<>(source.getAssets()));
        }
        return copy;
    }

    private static String capMessage(String ownerType) {
        return InstructionBlock.OWNER_FORM.equals(ownerType)
                ? "A form can have at most 20 read-only texts."
                : "At most 20 read-only texts.";
    }
}
