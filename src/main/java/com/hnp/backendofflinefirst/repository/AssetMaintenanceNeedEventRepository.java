package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.AssetMaintenanceNeedEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AssetMaintenanceNeedEventRepository extends JpaRepository<AssetMaintenanceNeedEvent, Long> {

    List<AssetMaintenanceNeedEvent> findByNeedIdOrderByOccurredAtAscIdAsc(Long needId);
}
