package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AssetConditionEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AssetConditionEventRepository extends JpaRepository<AssetConditionEvent, Long> {

    List<AssetConditionEvent> findByAssetIdOrderByOccurredAtDescIdDesc(Long assetId, Pageable pageable);
}
