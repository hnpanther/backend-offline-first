package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.config.ShippedAdminPasswordProbe;
import com.hnp.backendofflinefirst.entity.Role;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.entity.UserRole;
import com.hnp.backendofflinefirst.repository.RoleRepository;
import com.hnp.backendofflinefirst.repository.UserRepository;
import com.hnp.backendofflinefirst.repository.UserRoleRepository;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Issue R-12: an administrator still on the shipped password is found at startup, refused a
 * tablet token, and kept on the panel's password page until a new one is chosen.
 *
 * <p>The test profile turns the forced change off for the bootstrap account the other tests sign
 * in with, so the probe is built here with the rule on.
 */
class ShippedPasswordChangeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String SHIPPED = "admin123";
    private static final String NEW_PASSWORD = "a-new-site-password-1";

    @Autowired WebApplicationContext context;
    @Autowired RoleRepository roleRepository;
    @Autowired UserRepository userRepository;
    @Autowired UserRoleRepository userRoleRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired SessionRegistry sessionRegistry;
    @Autowired com.hnp.backendofflinefirst.repository.PermissionRepository permissionRepository;
    @Autowired com.hnp.backendofflinefirst.repository.RolePermissionRepository rolePermissionRepository;

    MockMvc mockMvc;
    ShippedAdminPasswordProbe probe;
    final List<User> seeded = new ArrayList<>();
    final List<Role> createdRoles = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        probe = new ShippedAdminPasswordProbe(userRepository, passwordEncoder, true);
    }

    @AfterEach
    void cleanUp() {
        for (User user : seeded) {
            for (Object principal : sessionRegistry.getAllPrincipals()) {
                if (principal instanceof AppUserDetails details && details.getUsername().equals(user.getUsername())) {
                    sessionRegistry.getAllSessions(principal, true)
                            .forEach(info -> sessionRegistry.removeSessionInformation(info.getSessionId()));
                }
            }
            userRoleRepository.deleteAll(userRoleRepository.findByUserId(user.getId()));
            userRepository.deleteById(user.getId());
        }
        seeded.clear();
        for (Role role : createdRoles) {
            rolePermissionRepository.deleteAll(rolePermissionRepository.findByRoleId(role.getId()));
            roleRepository.deleteById(role.getId());
        }
        createdRoles.clear();
    }

    @Test
    void theProbeFlagsOnlyActiveLocalAdministratorsOnTheShippedPassword() {
        User admin = seed("ADMIN", UserAuthType.LOCAL, SHIPPED, true);
        User changedAdmin = seed("ADMIN", UserAuthType.LOCAL, NEW_PASSWORD, true);
        User inactiveAdmin = seed("ADMIN", UserAuthType.LOCAL, SHIPPED, false);
        User operator = seed("OPERATOR", UserAuthType.LOCAL, SHIPPED, true);

        List<String> found = probe.flagShippedPasswords();

        assertThat(found).contains(admin.getUsername())
                .doesNotContain(changedAdmin.getUsername(), inactiveAdmin.getUsername(), operator.getUsername());
        assertThat(reload(admin).isMustChangePassword()).isTrue();
        assertThat(reload(changedAdmin).isMustChangePassword()).isFalse();
        assertThat(reload(operator).isMustChangePassword()).isFalse();
    }

    /**
     * Administrators are found by what they may do, not by the name of their role: a copy of the
     * ADMIN role under another name is just as dangerous on the published password.
     */
    @Test
    void anAdministratorRoleCopiedUnderAnotherNameIsFoundToo() {
        Role copy = new Role();
        copy.setCode("R12_ADMIN_COPY_" + System.nanoTime());
        copy.setName("مدیر دوم");
        copy.setCreatedAt(System.currentTimeMillis());
        copy = roleRepository.saveAndFlush(copy);
        Long permissionId = permissionRepository.findByCode("POST:/users/{id}/change-password").orElseThrow().getId();
        com.hnp.backendofflinefirst.entity.RolePermission grant = new com.hnp.backendofflinefirst.entity.RolePermission();
        grant.setRoleId(copy.getId());
        grant.setPermissionId(permissionId);
        rolePermissionRepository.saveAndFlush(grant);
        createdRoles.add(copy);
        User admin = seed(copy.getCode(), UserAuthType.HYBRID, SHIPPED, true);

        assertThat(probe.flagShippedPasswords()).contains(admin.getUsername());
        assertThat(reload(admin).isMustChangePassword()).isTrue();
    }

    @Test
    void aFlaggedAccountGetsNoTabletToken() throws Exception {
        User admin = flaggedAdmin();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + admin.getUsername() + "\",\"password\":\"" + SHIPPED + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void aFlaggedPanelSessionSeesOnlyThePasswordPageUntilItChangesThePassword() throws Exception {
        User admin = flaggedAdmin();

        MockHttpSession browser = login(admin.getUsername(), SHIPPED, "/account/password");
        mockMvc.perform(get("/users").session(browser))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/account/password"));
        mockMvc.perform(get("/account/password").session(browser))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("رمز پیش‌فرض")));

        // A wrong current password, and a new one equal to the current, both leave the flag.
        mockMvc.perform(post("/account/password").session(browser).with(csrf())
                        .param("currentPassword", "wrong")
                        .param("newPassword", NEW_PASSWORD)
                        .param("confirmPassword", NEW_PASSWORD))
                .andExpect(redirectedUrl("/account/password"));
        mockMvc.perform(post("/account/password").session(browser).with(csrf())
                        .param("currentPassword", SHIPPED)
                        .param("newPassword", SHIPPED)
                        .param("confirmPassword", SHIPPED))
                .andExpect(redirectedUrl("/account/password"));
        assertThat(reload(admin).isMustChangePassword()).isTrue();

        mockMvc.perform(post("/account/password").session(browser).with(csrf())
                        .param("currentPassword", SHIPPED)
                        .param("newPassword", NEW_PASSWORD)
                        .param("confirmPassword", NEW_PASSWORD))
                .andExpect(status().is3xxRedirection());

        User changed = reload(admin);
        assertThat(changed.isMustChangePassword()).isFalse();
        assertThat(passwordEncoder.matches(NEW_PASSWORD, changed.getPasswordHash())).isTrue();
        mockMvc.perform(get("/users").session(browser)).andExpect(status().isOk());
    }

    @Test
    void anAccountThatIsNotFlaggedSignsInAsBefore() throws Exception {
        User admin = seed("ADMIN", UserAuthType.LOCAL, NEW_PASSWORD, true);
        MockHttpSession browser = login(admin.getUsername(), NEW_PASSWORD, null);
        mockMvc.perform(get("/users").session(browser)).andExpect(status().isOk());
    }

    private User flaggedAdmin() {
        User admin = seed("ADMIN", UserAuthType.LOCAL, SHIPPED, true);
        assertThat(probe.flagShippedPasswords()).contains(admin.getUsername());
        return admin;
    }

    private MockHttpSession login(String username, String password, String expectedRedirect) throws Exception {
        MvcResult result = mockMvc.perform(post("/login")
                        .param("username", username)
                        .param("password", password)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        if (expectedRedirect != null) {
            assertThat(result.getResponse().getRedirectedUrl()).isEqualTo(expectedRedirect);
        } else {
            assertThat(result.getResponse().getRedirectedUrl()).isNotEqualTo("/account/password");
        }
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).isNotNull();
        return session;
    }

    private User seed(String roleCode, UserAuthType authType, String password, boolean active) {
        long now = System.nanoTime();
        User user = new User();
        user.setUsername("r12-" + roleCode.toLowerCase() + "-" + now);
        user.setPersonnelCode("PC-R12-" + now);
        user.setFullName("R-12 " + roleCode);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setActive(active);
        user.setAuthType(authType);
        user.setCreatedAt(System.currentTimeMillis());
        user.setUpdatedAt(System.currentTimeMillis());
        user = userRepository.save(user);
        Role role = roleRepository.findByCode(roleCode).orElseThrow();
        UserRole link = new UserRole();
        link.setUserId(user.getId());
        link.setRoleId(role.getId());
        userRoleRepository.save(link);
        seeded.add(user);
        return user;
    }

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }
}
