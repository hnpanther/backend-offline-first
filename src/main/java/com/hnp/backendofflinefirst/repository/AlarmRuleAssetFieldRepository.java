package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AlarmRuleAssetField;
import com.hnp.backendofflinefirst.entity.AlarmRuleFieldId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface AlarmRuleAssetFieldRepository extends JpaRepository<AlarmRuleAssetField, AlarmRuleFieldId> {

    /** Every link, in a stable order — asset rules are few, so one read serves the rule list. */
    List<AlarmRuleAssetField> findAllByOrderByAlarmRuleIdAscFieldDefinitionIdAsc();

    List<AlarmRuleAssetField> findByAlarmRuleId(Long alarmRuleId);

    /** The asset rules' rows for the assets of one round — what an evaluation needs, nothing more. */
    List<AlarmRuleAssetField> findByAssetIdIn(Collection<Long> assetIds);

    List<AlarmRuleAssetField> findByAssetId(Long assetId);
}
