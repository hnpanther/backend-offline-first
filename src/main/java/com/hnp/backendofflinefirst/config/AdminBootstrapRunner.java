package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.entity.UserRole;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.UserRoleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first administrator when no account holds the ADMIN role.
 *
 * <p>Runs before the other startup runners, so the readiness check that follows
 * ({@link ProductionReadinessRunner}) sees the account it created.
 */
@Component
@Order(AdminBootstrapRunner.ORDER)
@RequiredArgsConstructor
@Slf4j
public class AdminBootstrapRunner implements ApplicationRunner {

    /** Before every other runner; {@link ProductionReadinessRunner} runs last. */
    static final int ORDER = 0;

    /** The password the bootstrap account is created with. Published in this repository. */
    static final String SHIPPED_ADMIN_PASSWORD = "admin123";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final PasswordEncoder passwordEncoder;

    /** See {@link ShippedAdminPasswordProbe#FORCE_CHANGE_PROPERTY}. */
    @Value("${" + ShippedAdminPasswordProbe.FORCE_CHANGE_PROPERTY + ":true}")
    private boolean forceShippedPasswordChange;

    @Override
    public void run(ApplicationArguments args) {
        roleRepository.findByCode("ADMIN").ifPresent(adminRole -> {
            boolean hasAdmin = userRoleRepository.findAll().stream()
                    .anyMatch(ur -> adminRole.getId().equals(ur.getRoleId()));
            if (hasAdmin) return;

            long now = System.currentTimeMillis();
            User admin = new User();
            admin.setUsername("admin");
            admin.setFullName("مدیر سیستم");
            // personnel_code is NOT NULL; the bootstrap account needs a deterministic
            // placeholder the administrator can replace from the users page.
            admin.setPersonnelCode("ADMIN");
            admin.setPasswordHash(passwordEncoder.encode(SHIPPED_ADMIN_PASSWORD));
            // The password is published, so the first sign-in must replace it (issue R-12).
            admin.setMustChangePassword(forceShippedPasswordChange);
            admin.setAuthType(UserAuthType.LOCAL);
            admin.setActive(true);
            admin.setCreatedAt(now);
            admin.setUpdatedAt(now);
            userRepository.save(admin);

            UserRole ur = new UserRole();
            ur.setUserId(admin.getId());
            ur.setRoleId(adminRole.getId());
            userRoleRepository.save(ur);

            log.warn("Default admin user created: username=admin with the shipped password. "
                    + "The first sign-in must choose a new one.");
        });
    }
}
