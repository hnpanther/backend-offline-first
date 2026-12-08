package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.domain.ReferenceDocumentOwnerType;
import com.hnp.backendofflinefirst.entity.ReferenceDocumentLink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ReferenceDocumentLinkRepository extends JpaRepository<ReferenceDocumentLink, Long> {

    /**
     * The ACTIVE documents linked to these owners of one type, with their link, in display
     * order. One query per owner type, whatever the number of owners — the round bundle asks
     * three times (its template, its assets, their classes).
     */
    @Query("""
            SELECT l, d FROM ReferenceDocumentLink l, ReferenceDocument d
             WHERE d.id = l.documentId AND d.active = true
               AND l.ownerType = :type AND l.ownerId IN :ownerIds
             ORDER BY l.ownerId, l.sortOrder, d.title, d.id
            """)
    List<Object[]> findActiveByOwners(@Param("type") ReferenceDocumentOwnerType type,
                                      @Param("ownerIds") Collection<Long> ownerIds);

    Optional<ReferenceDocumentLink> findByOwnerTypeAndOwnerIdAndDocumentId(ReferenceDocumentOwnerType ownerType,
                                                                          Long ownerId, Long documentId);

    /** Whether the document is linked to any of these owners of one type — the read check. */
    boolean existsByDocumentIdAndOwnerTypeAndOwnerIdIn(Long documentId, ReferenceDocumentOwnerType ownerType,
                                                     Collection<Long> ownerIds);

    List<ReferenceDocumentLink> findByDocumentId(Long documentId);

    long countByDocumentId(Long documentId);

    @Query("SELECT COALESCE(MAX(l.sortOrder), -1) FROM ReferenceDocumentLink l WHERE l.ownerType = :type AND l.ownerId = :ownerId")
    int maxSortOrder(@Param("type") ReferenceDocumentOwnerType type, @Param("ownerId") Long ownerId);

    /** The document ids an owner links to — read before {@link #deleteByOwner} to retire orphans. */
    @Query("SELECT l.documentId FROM ReferenceDocumentLink l WHERE l.ownerType = :type AND l.ownerId = :ownerId")
    List<Long> documentIdsOf(@Param("type") ReferenceDocumentOwnerType type, @Param("ownerId") Long ownerId);

    @Modifying
    @Query("DELETE FROM ReferenceDocumentLink l WHERE l.ownerType = :type AND l.ownerId = :ownerId")
    int deleteByOwner(@Param("type") ReferenceDocumentOwnerType type, @Param("ownerId") Long ownerId);
}
