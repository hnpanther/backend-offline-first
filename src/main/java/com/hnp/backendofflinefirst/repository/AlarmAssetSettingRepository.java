package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AlarmAssetSetting;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface AlarmAssetSettingRepository extends JpaRepository<AlarmAssetSetting, Long> {

    List<AlarmAssetSetting> findByAssetIdInAndOwnRulesOnlyTrue(Collection<Long> assetIds);

    List<AlarmAssetSetting> findByOwnRulesOnlyTrue();
}
