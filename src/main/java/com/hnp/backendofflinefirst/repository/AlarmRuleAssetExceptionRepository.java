package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AlarmRuleAssetException;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AlarmRuleAssetExceptionRepository extends JpaRepository<AlarmRuleAssetException, Long> {

    List<AlarmRuleAssetException> findByAlarmRuleIdOrderByIdAsc(Long alarmRuleId);

    List<AlarmRuleAssetException> findByAssetIdIn(Collection<Long> assetIds);

    List<AlarmRuleAssetException> findByFieldDefinitionIdIn(Collection<Long> fieldDefinitionIds);

    Optional<AlarmRuleAssetException> findByAssetIdAndFieldDefinitionId(Long assetId, Long fieldDefinitionId);

    boolean existsByAlarmRuleIdAndFieldDefinitionIdIn(Long alarmRuleId, Collection<Long> fieldDefinitionIds);
}
