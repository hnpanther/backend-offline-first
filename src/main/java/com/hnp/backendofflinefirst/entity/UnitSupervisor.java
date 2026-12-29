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
     * «سرپرست اصلی» (V71; several per unit since V84). An alarm names every one of them whatever
     * the shift, and a request to another system puts them first. It changes no access.
     */
    @Column(name = "is_primary", nullable = false)
    private boolean primary;
}
