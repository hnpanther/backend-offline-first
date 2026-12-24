package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.TabletWatchExclusion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TabletWatchExclusionRepository extends JpaRepository<TabletWatchExclusion, Long> {

    Optional<TabletWatchExclusion> findByDeviceIdAndEndedAtIsNull(Long deviceId);

    Optional<TabletWatchExclusion> findBySessionIdAndEndedAtIsNull(Long sessionId);
}
