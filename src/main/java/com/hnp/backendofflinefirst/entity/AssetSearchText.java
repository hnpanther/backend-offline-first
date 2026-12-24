package com.hnp.backendofflinefirst.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * The search text of an asset (V80), for the JPQL queries that look for assets by text.
 *
 * <p>A second, read-only mapping of {@code asset_entries} rather than a field of
 * {@link AssetEntry}: the database generates the column, nothing shows it, and on the entity it
 * would be read with every asset and written into every audit row.
 */
@Entity
@Immutable
@Table(name = "asset_entries")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AssetSearchText {

    @Id
    private Long id;

    @Column(name = "search_text", insertable = false, updatable = false, columnDefinition = "TEXT")
    private String searchText;
}
