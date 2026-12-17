package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.domain.AssetActivationChangeType;
import com.hnp.backendofflinefirst.repository.AssetActivationHistoryRepository;
import com.hnp.backendofflinefirst.repository.AssetStatusChangeRequestRepository;
import com.hnp.backendofflinefirst.repository.AssetStatusHistoryRepository;

import com.hnp.backendofflinefirst.dto.BulkDeleteResult;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.LocationRepository;
import com.hnp.backendofflinefirst.repository.LogSheetEntryRepository;
import com.hnp.backendofflinefirst.repository.LogSheetTemplateAssetRepository;
import com.hnp.backendofflinefirst.repository.MainFunctionRepository;
import com.hnp.backendofflinefirst.repository.PlantSystemRepository;
import com.hnp.backendofflinefirst.repository.SubFunctionRepository;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class MasterDataDeleteService {

    private final LocationRepository locationRepository;
    private final PlantSystemRepository plantSystemRepository;
    private final MainFunctionRepository mainFunctionRepository;
    private final SubFunctionRepository subFunctionRepository;
    private final AssetEntryRepository assetEntryRepository;
    private final LogSheetEntryRepository logSheetEntryRepository;
    private final LogSheetTemplateAssetRepository logSheetTemplateAssetRepository;
    private final AssetStatusHistoryRepository assetStatusHistoryRepository;
    private final AssetActivationHistoryRepository assetActivationHistoryRepository;
    private final AssetStatusChangeRequestRepository assetStatusChangeRequestRepository;
    private final AssetFieldRecords assetFieldRecords;
    private final ReferenceDocumentLinkCleaner referenceDocumentLinkCleaner;
    private final TransactionTemplate transactionTemplate;

    public MasterDataDeleteService(LocationRepository locationRepository,
                                   PlantSystemRepository plantSystemRepository,
                                   MainFunctionRepository mainFunctionRepository,
                                   SubFunctionRepository subFunctionRepository,
                                   AssetEntryRepository assetEntryRepository,
                                   LogSheetEntryRepository logSheetEntryRepository,
                                   LogSheetTemplateAssetRepository logSheetTemplateAssetRepository,
                                   AssetStatusHistoryRepository assetStatusHistoryRepository,
                                   AssetActivationHistoryRepository assetActivationHistoryRepository,
                                   AssetStatusChangeRequestRepository assetStatusChangeRequestRepository,
                                   AssetFieldRecords assetFieldRecords,
                                   ReferenceDocumentLinkCleaner referenceDocumentLinkCleaner,
                                   PlatformTransactionManager transactionManager) {
        this.locationRepository = locationRepository;
        this.plantSystemRepository = plantSystemRepository;
        this.mainFunctionRepository = mainFunctionRepository;
        this.subFunctionRepository = subFunctionRepository;
        this.assetEntryRepository = assetEntryRepository;
        this.logSheetEntryRepository = logSheetEntryRepository;
        this.logSheetTemplateAssetRepository = logSheetTemplateAssetRepository;
        this.assetStatusHistoryRepository = assetStatusHistoryRepository;
        this.assetActivationHistoryRepository = assetActivationHistoryRepository;
        this.assetStatusChangeRequestRepository = assetStatusChangeRequestRepository;
        this.assetFieldRecords = assetFieldRecords;
        this.referenceDocumentLinkCleaner = referenceDocumentLinkCleaner;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public void deleteLocation(Long id) {
        doDeleteLocation(id);
    }

    @Transactional
    public void deletePlantSystem(Long id) {
        doDeletePlantSystem(id);
    }

    @Transactional
    public void deleteMainFunction(Long id) {
        doDeleteMainFunction(id);
    }

    @Transactional
    public void deleteSubFunction(Long id) {
        doDeleteSubFunction(id);
    }

    @Transactional
    public void deleteAssetEntry(Long id) {
        doDeleteAssetEntry(id);
    }

    public BulkDeleteResult deleteLocations(Collection<Long> ids) {
        return deleteAll(ids, this::doDeleteLocation);
    }

    public BulkDeleteResult deletePlantSystems(Collection<Long> ids) {
        return deleteAll(ids, this::doDeletePlantSystem);
    }

    public BulkDeleteResult deleteMainFunctions(Collection<Long> ids) {
        return deleteAll(ids, this::doDeleteMainFunction);
    }

    public BulkDeleteResult deleteSubFunctions(Collection<Long> ids) {
        return deleteAll(ids, this::doDeleteSubFunction);
    }

    public BulkDeleteResult deleteAssetEntries(Collection<Long> ids) {
        return deleteAll(ids, this::doDeleteAssetEntry);
    }

    private BulkDeleteResult deleteAll(Collection<Long> ids, ItemDeleter deleter) {
        BulkDeleteResult result = new BulkDeleteResult();
        if (ids == null || ids.isEmpty()) {
            return result;
        }
        Set<Long> unique = new LinkedHashSet<>(ids);
        for (Long id : unique) {
            if (id == null) {
                continue;
            }
            try {
                transactionTemplate.executeWithoutResult(status -> deleter.delete(id));
                result.addSuccess();
            } catch (Exception e) {
                result.addError(id, translateDeleteError(e));
            }
        }
        return result;
    }

    private void doDeleteLocation(Long id) {
        assertDeletableLocation(id);
        locationRepository.deleteById(id);
    }

    private void doDeletePlantSystem(Long id) {
        assertDeletablePlantSystem(id);
        plantSystemRepository.deleteById(id);
    }

    private void doDeleteMainFunction(Long id) {
        assertDeletableMainFunction(id);
        mainFunctionRepository.deleteById(id);
    }

    private void doDeleteSubFunction(Long id) {
        assertDeletableSubFunction(id);
        subFunctionRepository.deleteById(id);
    }

    private void doDeleteAssetEntry(Long id) {
        assertDeletableAssetEntry(id);
        assetEntryRepository.deleteById(id);
        referenceDocumentLinkCleaner.unlinkOwner(
                com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType.ASSET, id);
    }

    private void assertDeletableLocation(Long id) {
        if (locationRepository.existsByParentId(id)) {
            throw new IllegalStateException("This location has child locations and cannot be deleted.");
        }
        if (plantSystemRepository.existsByLocationId(id)) {
            throw new IllegalStateException("This location has plant systems and cannot be deleted.");
        }
        if (mainFunctionRepository.existsByLocationId(id) || subFunctionRepository.existsByLocationId(id)) {
            throw new IllegalStateException("This location is referenced by functions and cannot be deleted.");
        }
    }

    private void assertDeletablePlantSystem(Long id) {
        if (plantSystemRepository.existsByParentId(id)) {
            throw new IllegalStateException("This plant system has child systems and cannot be deleted.");
        }
        if (mainFunctionRepository.existsBySystemId(id) || subFunctionRepository.existsBySystemId(id)) {
            throw new IllegalStateException("This plant system is referenced by functions and cannot be deleted.");
        }
    }

    private void assertDeletableMainFunction(Long id) {
        if (mainFunctionRepository.existsByParentId(id)) {
            throw new IllegalStateException("This main function has child main functions and cannot be deleted.");
        }
        if (subFunctionRepository.existsByMainFunctionId(id)) {
            throw new IllegalStateException("This main function has sub functions and cannot be deleted.");
        }
    }

    private void assertDeletableSubFunction(Long id) {
        if (subFunctionRepository.existsByParentId(id)) {
            throw new IllegalStateException("This sub function has child sub functions and cannot be deleted.");
        }
        if (assetEntryRepository.existsBySubFunctionId(id)) {
            throw new IllegalStateException("This sub function has asset entries and cannot be deleted.");
        }
    }

    private void assertDeletableAssetEntry(Long id) {
        if (logSheetEntryRepository.existsByAssetId(id)) {
            throw new IllegalStateException("This asset entry is referenced by log sheets and cannot be deleted.");
        }
        // Frozen (EXPLICIT) templates hold asset ids directly and the FK is RESTRICT, so guard
        // here to fail with a readable message instead of a raw constraint violation.
        if (logSheetTemplateAssetRepository.existsByAssetId(id)) {
            throw new IllegalStateException("This asset entry is used by a fixed-list log sheet template and cannot be deleted.");
        }
        // The three tables below are ON DELETE CASCADE from asset_entries, so the database would
        // not refuse — it would delete them with the asset, silently. Each is a record of
        // something that happened to this machine: a status somebody set, an activation somebody
        // toggled, a change an operator reported. An asset with any of them is history, and is
        // deactivated rather than deleted (the CREATED activation row every asset is born with
        // is not history of that kind, and does not count).
        if (assetStatusHistoryRepository.existsByAssetId(id)
                || assetActivationHistoryRepository.existsByAssetIdAndChangeTypeNot(id, AssetActivationChangeType.CREATED)
                || assetStatusChangeRequestRepository.existsByAssetId(id)) {
            throw new IllegalStateException("This asset entry has recorded history and cannot be deleted.");
        }
        // The log-sheet check above misses an asset that was only ever read through a form
        // (V40, V56): its form readings, its alarms with their events, and its condition history
        // are ON DELETE CASCADE from the asset too, and a maintenance need is RESTRICT (a raw
        // constraint error otherwise). The filings themselves would survive, naming an asset
        // that no longer exists. Roadmap §62, server inventory.
        if (assetFieldRecords.existFor(id)) {
            throw new IllegalStateException("This asset entry has form readings or alarms and cannot be deleted.");
        }
    }

    private static String translateDeleteError(Exception e) {
        if (e instanceof IllegalStateException ise) {
            return ErrorTranslator.toFa(ise.getMessage());
        }
        if (e instanceof DataIntegrityViolationException dive) {
            return ErrorTranslator.dataIntegrityViolation(dive);
        }
        return ErrorTranslator.toFa(e.getMessage());
    }

    @FunctionalInterface
    private interface ItemDeleter {
        void delete(Long id);
    }
}
