package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.MobileInventoryEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MobileInventoryEventRepository extends JpaRepository<MobileInventoryEvent, Long> {

    List<MobileInventoryEvent> findTop50ByInventoryIdOrderByOccurredAtDescIdDesc(long inventoryId);
}
