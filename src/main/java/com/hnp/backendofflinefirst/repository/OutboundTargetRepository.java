package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.OutboundTarget;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OutboundTargetRepository extends JpaRepository<OutboundTarget, Long> {

    List<OutboundTarget> findAllByOrderByNameAsc();

    @Query("SELECT t FROM OutboundTarget t WHERE LOWER(t.name) = LOWER(:name)")
    Optional<OutboundTarget> findByNameIgnoreCase(@Param("name") String name);

    /** Held while its address, credential and headers are read together: an edit in between would mix two systems. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
    @Query("SELECT t FROM OutboundTarget t WHERE t.id = :id")
    Optional<OutboundTarget> findByIdForShare(@Param("id") Long id);

    /** Whether anything encrypted is stored — the boot check refuses to start without the key then. */
    @Query("SELECT COUNT(t) > 0 FROM OutboundTarget t WHERE t.authSecretEnc IS NOT NULL")
    boolean anyEncryptedCredential();
}
