package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * A reference document shown on one owner (V60). The owner has no foreign key — it is one of
 * four tables — so deleting an owner removes its links in the same transaction.
 */
@Entity
@Table(name = "reference_document_links")
@Getter
@Setter
public class ReferenceDocumentLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "owner_type", nullable = false, length = 20)
    private ReferenceDocumentOwnerType ownerType;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    /** Display order within the owner; ties fall back to the title. */
    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;
}
