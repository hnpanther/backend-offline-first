package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.ActionSource;
import com.hnp.backendofflinefirst.domain.AssetValues;
import com.hnp.backendofflinefirst.domain.AwaitingAssets;
import com.hnp.backendofflinefirst.domain.FormSubmissionActionType;
import com.hnp.backendofflinefirst.domain.FormSubmissionStatus;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.repository.FormSubmissionRepository;
import com.hnp.backendofflinefirst.util.ReferenceLabelService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * «منتظر شناسایی تجهیز» (V92): a filing was accepted with a code or tag that names no equipment the field
 * may hold. It raises no need until a supervisor of the filing unit says which equipment it is. The system
 * never guesses from a similar code.
 */
@Service
@RequiredArgsConstructor
public class AssetIdentificationService {

    private final FormSubmissionRepository submissionRepository;
    private final FormAccessService formAccessService;
    private final FormFieldService formFieldService;
    private final AssetFieldQueryService assetFieldQueryService;
    private final AssetAccessService assetAccessService;
    private final FormSubmissionRevisionService revisionService;
    private final FormSubmissionActionLogger actionLogger;
    private final FormParameterReadingService formParameterReadings;
    private final MaintenanceNeedService maintenanceNeeds;
    private final ReferenceLabelService labels;

    @Transactional(readOnly = true)
    public Page<FormSubmission> findVisible(Pageable pageable) {
        Set<Long> unitIds = assetAccessService.visibleUnitIds();
        return unitIds != null && unitIds.isEmpty() ? Page.empty(pageable) : submissionRepository.findAwaitingAsset(unitIds, pageable);
    }

    /** What is still unrecognised in this filing; nothing while it is a draft or voided. */
    public List<AwaitingAssets.Place> places(FormSubmission filing) {
        return !filing.isAwaitingAsset() || !identifiable(filing) ? List.of()
                : AwaitingAssets.of(formFieldService.resolveForSubmission(filing), filing.getFormData());
    }

    public boolean mayIdentify(Long userId, FormSubmission filing) {
        try {
            formAccessService.assertCanReview(userId, filing);
            return true;
        } catch (AccessDeniedException refused) {
            return false;
        }
    }

    /** The equipment the field itself may hold, in the caller's own reach: the same rule its filer had. */
    @Transactional(readOnly = true)
    public List<AssetFieldQueryService.AssetHit> search(Long userId, Long filingId, String path, String q, int limit) {
        FormSubmission filing = formAccessService.requireVisible(userId, filingId);
        formAccessService.assertCanReview(userId, filing);
        AwaitingAssets.Place place = place(filing, path);
        return assetFieldQueryService.search(place.dataType(), place.validation(), assetAccessService.visibleUnitIds(), q, limit);
    }

    /**
     * Writes the equipment into the answer, keeping what the operator had written. The former answers go to
     * the filing's history, and the need and the alarms of its lines are judged as at submit.
     */
    @Transactional
    public FormSubmission identify(Long userId, Long filingId, String path, Long assetId, Long expectedUpdatedAt) {
        FormSubmission filing = formAccessService.requireVisibleForUpdate(userId, filingId);
        formAccessService.assertCanReview(userId, filing);
        if (expectedUpdatedAt != null && !Objects.equals(expectedUpdatedAt, filing.getUpdatedAt())) {
            throw new IllegalStateException("The form has changed since it was opened. Review the latest server answers.");
        }
        AwaitingAssets.Place place = place(filing, path);
        if (assetId == null) {
            throw new IllegalArgumentException("Choose the equipment.");
        }
        AssetEntry asset = assetFieldQueryService.resolve(place.dataType(), place.validation(), assetAccessService.visibleUnitIds(),
                AssetValues.parse("id:" + assetId));
        if (asset == null) {
            throw new IllegalArgumentException("Asset is outside this field's coverage: " + assetId);
        }
        long now = Math.max(System.currentTimeMillis(), (filing.getUpdatedAt() == null ? 0 : filing.getUpdatedAt()) + 1);
        Map<String, Object> resolved = AssetValues.resolved(asset.getId(), asset.getAssetCode(), asset.getAssetName(), asset.getNfcTagId(),
                asset.getClassId(), asset.getSubFunctionId(), null);
        revisionService.recordSupersededAnswers(filing, userId, ActionSource.WEB, now);
        filing.setFormData(AwaitingAssets.fill(filing.getFormData(), place,
                before -> AssetValues.identified(resolved, before, userId, labels.userDisplayName(userId), now)));
        filing.setAwaitingAsset(!AwaitingAssets.of(formFieldService.resolveForSubmission(filing), filing.getFormData()).isEmpty());
        filing.setUpdatedAt(now);
        FormSubmission saved = submissionRepository.save(filing);
        actionLogger.record(saved.getId(), FormSubmissionActionType.IDENTIFY_ASSET, ActionSource.WEB, userId,
                place.label() + ": «" + place.raw() + "» ← " + asset.getAssetCode() + " " + Objects.toString(asset.getAssetName(), ""));
        formParameterReadings.sync(saved);
        maintenanceNeeds.syncFromFiling(saved);
        return saved;
    }

    private AwaitingAssets.Place place(FormSubmission filing, String path) {
        if (!identifiable(filing)) {
            throw new IllegalStateException("Only the equipment of a submitted form can be identified.");
        }
        return places(filing).stream().filter(place -> place.path().equals(path)).findFirst()
                .orElseThrow(() -> new IllegalStateException("This equipment has already been identified."));
    }

    private static boolean identifiable(FormSubmission filing) {
        return filing.getStatus() == FormSubmissionStatus.SUBMITTED || filing.getStatus() == FormSubmissionStatus.APPROVED;
    }
}
