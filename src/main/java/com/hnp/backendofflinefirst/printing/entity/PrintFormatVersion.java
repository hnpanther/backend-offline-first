package com.hnp.backendofflinefirst.printing.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.List;

/**
 * One version of a print format; never updated after it is written. A record prints with the version
 * in force when it was finished ({@code PrintFormatService#versionFor}), so changing a format does
 * not change how an old record looks.
 */
@Entity
@Table(name = "print_format_versions")
@Data
public class PrintFormatVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "print_format_id", nullable = false, updatable = false)
    private Long printFormatId;
    @Column(name = "version_no", nullable = false, updatable = false)
    private Integer versionNo;
    @Column(name = "effective_from", nullable = false, updatable = false)
    private Long effectiveFrom;
    @Column(name = "document_code")
    private String documentCode;
    @Column(name = "document_revision")
    private String documentRevision;
    @Column(name = "landscape", nullable = false)
    private boolean landscape;
    @Column(name = "include_photos", nullable = false)
    private boolean includePhotos = true;
    @Column(name = "file_name")
    private String fileName;
    @Column(name = "size_bytes")
    private Long sizeBytes;
    @Column(name = "sha256")
    private String sha256;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "markers")
    private List<String> markers;
    /** Fonts the file names; a leading {@code +} marks one the file carries itself. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "fonts")
    private List<String> fonts;
    @Column(name = "created_by_user_id")
    private Long createdByUserId;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
}
