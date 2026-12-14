package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.OutboundTargetHeader;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface OutboundTargetHeaderRepository extends JpaRepository<OutboundTargetHeader, OutboundTargetHeader.Key> {

    List<OutboundTargetHeader> findByTargetIdOrderByPositionAsc(Long targetId);

    @Query("SELECT COUNT(h) > 0 FROM OutboundTargetHeader h WHERE h.secret = true")
    boolean anySecret();
}
