package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.ReferenceDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface ReferenceDocumentRepository extends JpaRepository<ReferenceDocument, Long> {

    /** The row a replacement or withdrawal changes, locked so two editors cannot both replace it. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM ReferenceDocument d WHERE d.id = :id")
    Optional<ReferenceDocument> findByIdForUpdate(@Param("id") Long id);
}
