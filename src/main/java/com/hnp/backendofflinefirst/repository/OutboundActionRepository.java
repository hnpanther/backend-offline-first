package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.OutboundAction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OutboundActionRepository extends JpaRepository<OutboundAction, Long> {

    List<OutboundAction> findAllByOrderByLabelAscIdAsc();

    List<OutboundAction> findByActiveTrueOrderByLabelAscIdAsc();

    boolean existsByTargetId(Long targetId);
}
