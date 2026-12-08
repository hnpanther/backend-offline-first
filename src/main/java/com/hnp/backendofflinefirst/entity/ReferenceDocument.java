package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * One published reference file (V60, roadmap §61 A) — a PDF a template, form, asset or class
 * links to through {@link ReferenceDocumentLink}. Replacing it writes a new row and moves the
 * links; this row is then inactive and never rewritten, so no link ever points at bytes that
 * changed under it.
 */
@Entity
@Table(name = "reference_documents")
@Getter
@Setter
public class ReferenceDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private String description;

    /** The uploaded name, offered back as the download name. Never a path. */
    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(name = "mime_type", nullable = false)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private Long sizeBytes;

    /** Hex SHA-256 of the stored bytes; null only on a row folded in from a hand-written guide. */
    private String sha256;

    @Column(name = "storage_key", nullable = false)
    private String storageKey;

    @Column(nullable = false)
    private Integer revision = 1;

    @Column(name = "supersedes_document_id")
    private Long supersedesDocumentId;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "uploaded_by_user_id")
    private Long uploadedByUserId;

    @Column(name = "uploaded_at", nullable = false)
    private Long uploadedAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
