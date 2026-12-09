package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.InstructionBlock;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface InstructionBlockRepository extends JpaRepository<InstructionBlock, Long> {

    List<InstructionBlock> findByOwnerTypeAndOwnerIdAndRetiredFalseOrderBySortOrderAscIdAsc(
            String ownerType, Long ownerId);

    List<InstructionBlock> findByOwnerTypeAndOwnerIdInAndRetiredFalseOrderBySortOrderAscIdAsc(
            String ownerType, Collection<Long> ownerIds);

    boolean existsByOwnerTypeAndOwnerIdAndRetiredFalse(String ownerType, Long ownerId);

    Optional<InstructionBlock> findByIdAndOwnerTypeAndOwnerId(Long id, String ownerType, Long ownerId);

    Optional<InstructionBlock> findFirstByOwnerTypeAndOwnerIdAndRetiredFalseOrderBySortOrderDesc(
            String ownerType, Long ownerId);

    long countByOwnerTypeAndOwnerIdAndRetiredFalse(String ownerType, Long ownerId);

    void deleteByOwnerTypeAndOwnerId(String ownerType, Long ownerId);
}
