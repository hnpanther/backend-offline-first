package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * One read-only text placed among a form's fields. It is not a field: it has no key and no answer.
 */
@Data
@Entity
@Table(name = "instruction_blocks")
public class InstructionBlock {

    public static final String OWNER_FORM = "FORM";
    public static final String OWNER_CLASS = "CLASS";
    public static final String OWNER_ASSET = "ASSET";
    public static final String OWNER_TEMPLATE = "TEMPLATE";
    public static final String OWNER_LOG_SHEET = "LOG_SHEET";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_type", nullable = false, length = 20)
    private String ownerType;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "body", nullable = false, length = 2000)
    private String body;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "retired", nullable = false)
    private boolean retired;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
