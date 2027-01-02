package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.LogSheetTemplateAsset;
import com.hnp.backendofflinefirst.entity.LogSheetTemplateAssetId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface LogSheetTemplateAssetRepository
        extends JpaRepository<LogSheetTemplateAsset, LogSheetTemplateAssetId> {

    List<LogSheetTemplateAsset> findByTemplateId(Long templateId);

    void deleteByTemplateId(Long templateId);

    /** Delete-guard: an asset frozen into a template must not be hard-deleted. */
    boolean existsByAssetId(Long assetId);

    /** An inactive asset still named by a hand-picked list: generation leaves it out (issue R-88). */
    interface RetiredMember {
        Long getTemplateId();
        Long getAssetId();
        String getAssetCode();
        String getAssetName();
        Long getSubFunctionId();
        Long getClassId();
    }

    @Query("""
            SELECT ta.templateId AS templateId, a.id AS assetId, a.assetCode AS assetCode, a.assetName AS assetName,
                   a.subFunctionId AS subFunctionId, a.classId AS classId
              FROM LogSheetTemplateAsset ta JOIN AssetEntry a ON a.id = ta.assetId
             WHERE ta.templateId IN :templateIds AND a.active = false
             ORDER BY ta.templateId, a.assetCode
            """)
    List<RetiredMember> findRetired(@Param("templateIds") java.util.Collection<Long> templateIds);

    @Query("SELECT ta.assetId FROM LogSheetTemplateAsset ta WHERE ta.templateId = :templateId")
    List<Long> findAssetIdsByTemplateId(@Param("templateId") Long templateId);
}
