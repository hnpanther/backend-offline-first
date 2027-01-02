package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.ToString;

import java.io.Serializable;

/** One fixed header of a target system (V71), at most five. A secret one is stored encrypted. */
@Entity
@Table(name = "outbound_target_headers")
@IdClass(OutboundTargetHeader.Key.class)
@Data
public class OutboundTargetHeader {

    @Id
    @Column(name = "target_id")
    private Long targetId;

    @Id
    @Column(name = "position")
    private Integer position;

    @Column(name = "name", nullable = false, length = 64)
    private String name;

    /** The value itself, or its ciphertext when {@link #secret}. */
    @ToString.Exclude
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "value_stored", nullable = false)
    private String valueStored;

    @Column(name = "secret", nullable = false)
    private boolean secret;

    @Data
    public static class Key implements Serializable {
        private Long targetId;
        private Integer position;
    }
}
