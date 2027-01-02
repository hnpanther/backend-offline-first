package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.FieldCaptureSupport;
import com.hnp.backendofflinefirst.domain.ReadingSource;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.dto.FormAssetCardDto;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormField;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * The asset card under a form's equipment field (V92): the card of a round, for the equipment the filer has just chosen.
 *
 * <p>A field that searches the whole plant lets its filer <em>name</em> any equipment. It must not let them read any
 * equipment's past, so what is outside their units answers with the reduced state and nothing else.
 *
 * <p>The two settings are those of the form as it is now: they change what is shown, never what is stored. The caller
 * has already checked that the form, or the draft, is this person's to fill.
 */
@Service
@RequiredArgsConstructor
public class FormAssetCardService {

    private final FormFieldService formFieldService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AssetAccessService assetAccessService;
    private final AssetCardService assetCardService;

    /** @param historyAllowed whether this person is shown an asset's past at all (on a tablet, the V83 switch) */
    @Transactional(readOnly = true)
    public FormAssetCardDto card(Long formId, String fieldKey, Long assetId, boolean historyAllowed) {
        Chosen chosen = require(formId, fieldKey, assetId);
        boolean history = chosen.history() && historyAllowed;
        AssetCardDto full = assetCardService.cardsOf(List.of(chosen.asset()), null, history).get(assetId);
        List<FormAssetCardDto.Parameter> parameters = history
                ? assetFieldQueryService.parametersOf(chosen.asset()).stream()
                        .map(parameter -> new FormAssetCardDto.Parameter(parameter.key(), parameter.label())).toList()
                : null;
        return new FormAssetCardDto(chosen.state(), history, !chosen.own(), shown(full, chosen), parameters);
    }

    /** Older rounds and filings; refused wherever {@link #card} would not have shown any. */
    @Transactional(readOnly = true)
    public AssetCardDto.HistoryPage history(Long formId, String fieldKey, Long assetId, Long beforeAt, Long beforeSheetId,
                                            Long beforeFilingId, ReadingSource source, Integer limit) {
        if (!require(formId, fieldKey, assetId).history()) {
            throw new AccessDeniedException("Asset history is not shown for this field.");
        }
        return assetCardService.history(assetId, null, beforeAt, beforeSheetId, beforeFilingId, source, limit);
    }

    /** @param history the field shows it and the equipment is the filer's to read about */
    private record Chosen(AssetEntry asset, boolean own, boolean state, boolean history) {
    }

    private Chosen require(Long formId, String fieldKey, Long assetId) {
        FormField field = formFieldService.requireActiveField(formId, fieldKey);
        boolean state = FieldCaptureSupport.showsAssetState(field.getDataType(), field.getValidation());
        boolean history = FieldCaptureSupport.showsAssetHistory(field.getDataType(), field.getValidation());
        AssetEntry asset = !state && !history ? null : assetFieldQueryService.resolve(field.getDataType(), field.getValidation(),
                assetAccessService.visibleUnitIds(), AssetValues.parse("id:" + assetId));
        if (asset == null || !Objects.equals(asset.getId(), assetId)) {
            throw new AccessDeniedException("The asset card is not shown for this field.");
        }
        boolean own = assetAccessService.canView(asset);
        return new Chosen(asset, own, state, history && own);
    }

    /** The card without what the field does not show, and without what another unit keeps to itself. */
    private static AssetCardDto shown(AssetCardDto card, Chosen chosen) {
        boolean whole = chosen.state() && chosen.own();
        return new AssetCardDto(whole ? card.criticality() : null, whole ? card.operationalStatus() : null,
                chosen.state() ? card.alarmLevel() : null, chosen.state() ? card.alarms() : null, card.recentRounds(),
                whole ? card.condition() : null, whole && card.conditionReviewed(), chosen.state() ? card.needs() : null,
                card.asOf(), card.historyMaxRounds(), card.recentFilings());
    }
}
