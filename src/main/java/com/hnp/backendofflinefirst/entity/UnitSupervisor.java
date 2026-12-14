package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.*;
import lombok.Data;

@Entity
@Table(name = "unit_supervisors")
@IdClass(UnitUserId.class)
@Data
public class UnitSupervisor {
    @Id
    @Column(name = "unit_id")
    private Long unitId;

    @Id
    @Column(name = "user_id")
    private Long userId;

    /**
     * V71 «سرپرست اصلی»: at most one per unit (a partial unique index). The supervisor a request
     * to another system sends when it sends only the first.
     */
    @Column(name = "is_primary", nullable = false)
    private boolean primary;
}
