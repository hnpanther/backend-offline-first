package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.MobileInventoryItem;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;

public interface MobileInventoryItemRepository extends JpaRepository<MobileInventoryItem, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM MobileInventoryItem i WHERE i.id = :id")
    Optional<MobileInventoryItem> findLocked(@Param("id") long id);

    boolean existsByOperationalUnitId(Long operationalUnitId);

    @Query("""
            SELECT COUNT(i) > 0 FROM MobileInventoryItem i
            WHERE LOWER(i.tag) = LOWER(:tag) AND i.id <> :id
            """)
    boolean tagTaken(@Param("tag") String tag, @Param("id") long id);

    @Query("""
            SELECT COUNT(i) > 0 FROM MobileInventoryItem i
            WHERE i.serialNumber IS NOT NULL
              AND LOWER(i.serialNumber) = LOWER(:serial)
              AND i.id <> :id
            """)
    boolean serialTaken(@Param("serial") String serial, @Param("id") long id);

    @Query("""
            SELECT COUNT(i) > 0 FROM MobileInventoryItem i
            WHERE i.id <> :id AND (i.imei1 = :imei OR i.imei2 = :imei)
            """)
    boolean imeiTaken(@Param("imei") String imei, @Param("id") long id);

    /**
     * {@code q} is never null — an empty string is "no search". {@code restricted} false ignores
     * {@code unitIds}; the caller still passes a non-empty list so the {@code IN} is typed.
     */
    @Query("""
            SELECT i FROM MobileInventoryItem i
            WHERE (:q = ''
                OR LOWER(i.tag) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(i.displayName, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(i.manufacturer, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(i.model, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                OR LOWER(COALESCE(i.serialNumber, '')) LIKE LOWER(CONCAT('%', :q, '%'))
                OR COALESCE(i.simSerial, '') LIKE CONCAT('%', :q, '%')
                OR COALESCE(i.imei1, '') LIKE CONCAT('%', :q, '%')
                OR COALESCE(i.imei2, '') LIKE CONCAT('%', :q, '%'))
              AND (:restricted = FALSE OR i.operationalUnitId IN :unitIds)
            """)
    Page<MobileInventoryItem> search(@Param("q") String q,
                                     @Param("restricted") boolean restricted,
                                     @Param("unitIds") Collection<Long> unitIds,
                                     Pageable pageable);
}
