package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds administrators who still sign in with the shipped bootstrap password (issue R-12).
 *
 * <p>The readiness check could never see this: it is a database row behind a hash. Checking it
 * costs one password hash comparison per account checked, once per start. The comparison is the
 * same one a sign-in makes.
 *
 * <p>"Administrator" is asked by permission, not by role name: an active account with a local
 * password (LOCAL or HYBRID) whose roles grant {@code POST:/users/{id}/change-password}, the right
 * to set anyone's password. That is the ADMIN role and any copy of it under another name, and a
 * handful of rows, not every operator. An Active Directory account's password is not stored here.
 *
 * <p>Each one found is also flagged {@code must_change_password}, so an installation that ran
 * before V50 gets the same forced change as a new one.
 */
@Component
public class ShippedAdminPasswordProbe {

    /**
     * Whether an account on the shipped password must change it before anything else. On by
     * default. The test profile turns it off, because many integration tests sign in as the
     * bootstrap account; the tests of this rule turn it back on.
     */
    public static final String FORCE_CHANGE_PROPERTY = "app.security.shipped-admin-password.force-change";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final boolean forceChange;

    public ShippedAdminPasswordProbe(UserRepository userRepository,
                                     PasswordEncoder passwordEncoder,
                                     @Value("${" + FORCE_CHANGE_PROPERTY + ":true}") boolean forceChange) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.forceChange = forceChange;
    }

    /**
     * Usernames of active administrators whose local password is the shipped one, each flagged to
     * change it when the rule is on.
     */
    @Transactional
    public List<String> flagShippedPasswords() {
        List<String> found = new ArrayList<>();
        for (User user : userRepository.findActiveLocalPasswordHoldersOf(PermissionCodes.POST_USERS_CHANGE_PASSWORD)) {
            if (!usesShippedPassword(user)) {
                continue;
            }
            found.add(user.getUsername());
            if (forceChange && !user.isMustChangePassword()) {
                user.setMustChangePassword(true);
                userRepository.save(user);
            }
        }
        return found;
    }

    private boolean usesShippedPassword(User user) {
        return user.getPasswordHash() != null
                && !user.getPasswordHash().isBlank()
                && passwordEncoder.matches(AdminBootstrapRunner.SHIPPED_ADMIN_PASSWORD, user.getPasswordHash());
    }
}
