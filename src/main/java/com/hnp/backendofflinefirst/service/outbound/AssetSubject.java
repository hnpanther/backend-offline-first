package com.hnp.backendofflinefirst.service.outbound;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hnp.backendofflinefirst.domain.OutboundSubjectType;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.OutboundAction;
import com.hnp.backendofflinefirst.entity.OutboundRequest;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.service.AssetAccessService;
import com.hnp.backendofflinefirst.service.outbound.OutboundActionDefinition.Filters;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.hnp.backendofflinefirst.service.outbound.OutboundBodies.put;

/** A button on an asset's «وضعیت سلامت» page (V89): the asset itself, outside any round. */
@Component
@RequiredArgsConstructor
class AssetSubject implements ActionSubject {

    private final AssetAccessService accessService;
    private final AssetEntryRepository assetRepository;
    private final AssetClassFamilies classFamilies;

    @Override
    public OutboundSubjectType type() {
        return OutboundSubjectType.ASSET;
    }

    @Override
    public String idFact() {
        return "asset.id";
    }

    @Override
    public ActionRecord view(Long assetId) {
        return record(accessService.requireVisible(assetId));
    }

    /** No lock: a press changes nothing on the asset, and one open request per button is the index's rule. */
    @Override
    public ActionRecord lock(Long assetId) {
        return view(assetId);
    }

    private ActionRecord record(AssetEntry asset) {
        return new ActionRecord(type(), asset.getId(), null, assetRepository.findOwningUnitIds(asset.getId()).stream().findFirst().orElse(null),
                asset.isActive() ? null : "این تجهیز غیرفعال است؛ درخواستی برای آن فرستاده نمی‌شود.",
                null, RecordFields.NONE, asset);
    }

    @Override
    public boolean matches(ActionRecord record, Filters filters) {
        AssetEntry asset = (AssetEntry) record.source();
        return classFamilies.allows(filters.classIds(), asset.getClassId())
                && (filters.unitIds().isEmpty() || assetRepository.existsVisibleByIdAndUnitIds(filters.unitIds(), asset.getId()));
    }

    @Override
    public void facts(ActionRecord record, Map<String, Object> v, OutboundFacts shared) {
        AssetEntry asset = (AssetEntry) record.source();
        shared.asset(asset.getId(), asset.getAssetCode(), asset.getAssetName(), v);
    }

    @Override
    public void envelope(ObjectNode data, OutboundFacts.Facts facts, OutboundBodies shared) {
        put(data, "previousRequestId", facts.get("request.previousId"));
        ObjectNode asset = shared.asset(data, facts);
        put(asset, "condition", facts.get("asset.condition"));
        shared.unit(asset, facts);
    }

    @Override
    public void stamp(OutboundRequest row, ActionRecord record) {
        row.setAssetId(record.id());
    }

    /** The asset's history of requests is the list of requests on its page; it has no other log. */
    @Override
    public void history(OutboundRequest row, OutboundEvent event, String note, Long actorUserId) {
    }

    @Override
    public List<ActionRecord> recent(OutboundAction action) {
        return assetRepository.findTop30ByActiveTrueOrderByIdDesc().stream()
                .filter(accessService::canView).map(this::record).toList();
    }
}
