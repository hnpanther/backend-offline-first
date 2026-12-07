package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.MobileInventoryEnrolment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MobileInventoryEnrolmentRepository extends JpaRepository<MobileInventoryEnrolment, Long> {

    Optional<MobileInventoryEnrolment> findByInventoryIdAndUnlinkedAtIsNull(long inventoryId);

    List<MobileInventoryEnrolment> findByInventoryIdInAndUnlinkedAtIsNull(Collection<Long> inventoryIds);

    List<MobileInventoryEnrolment> findByDeviceIdInAndUnlinkedAtIsNull(Collection<Long> deviceIds);

    boolean existsByDeviceIdAndUnlinkedAtIsNullAndInventoryIdNot(long deviceId, long inventoryId);
}
