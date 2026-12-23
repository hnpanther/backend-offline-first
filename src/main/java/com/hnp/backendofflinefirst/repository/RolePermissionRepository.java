package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.RolePermission;
import com.hnp.backendofflinefirst.entity.RolePermissionId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Set;

public interface RolePermissionRepository extends JpaRepository<RolePermission, RolePermissionId> {
    List<RolePermission> findByRoleId(Long roleId);
    void deleteByRoleId(Long roleId);

    @Query("SELECT rp.roleId FROM RolePermission rp JOIN Permission p ON p.id = rp.permissionId WHERE p.code = :code")
    Set<Long> findRoleIdsByPermissionCode(@Param("code") String code);
}
