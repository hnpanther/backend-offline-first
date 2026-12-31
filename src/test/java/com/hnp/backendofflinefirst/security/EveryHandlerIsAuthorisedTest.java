package com.hnp.backendofflinefirst.security;

import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every endpoint this application declares names the authority it needs, or is on the list below
 * with the reason it does not. A handler added without {@code @PreAuthorize} is reachable by any
 * signed-in person, and nothing else in the suite would notice.
 */
class EveryHandlerIsAuthorisedTest extends AbstractPostgresIntegrationTest {

    /** Reachable without an authority, on purpose. Adding a line here is a security decision. */
    private static final Set<String> OPEN = Set.of(
            // Before there is a session: the sign-in itself and the device's own enrolment.
            "/api/auth/login", "/api/auth/challenge",
            // V82: the code after a right password; the awaited sign-in is what authorises them.
            "/api/auth/otp", "/api/auth/otp/resend", "/login/otp", "/login/otp/resend",
            // V86: the picture of digits, which is typed together with the password.
            "/api/auth/captcha", "/login/captcha",
            "/api/devices/enrollment-requests", "/api/devices/enrollment-requests/confirm",
            // A revoked tablet has no session; it proves itself with its own key (V28).
            "/api/devices/enrollment-requests/wipe-confirm",
            "/api/health", "/login");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    @DisplayName("no endpoint is reachable without a declared authority, except the listed ones")
    void everyHandlerDeclaresItsAuthority() {
        Set<String> undeclared = new TreeSet<>();
        int[] seen = {0};
        mapping.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.hnp.")) return;
            seen[0]++;
            if (declaresAuthority(handler)) return;
            for (String path : info.getPatternValues()) {
                // The integration chain authenticates a key, and the key's own grants are checked in
                // its services: a role authority has no meaning there.
                if (!path.startsWith("/integration/") && !OPEN.contains(path)) undeclared.add(path);
            }
        });
        assertThat(seen[0]).as("the application's own handlers were found").isGreaterThan(300);
        assertThat(undeclared).isEmpty();
    }

    private static boolean declaresAuthority(HandlerMethod handler) {
        return AnnotatedElementUtils.hasAnnotation(handler.getMethod(), PreAuthorize.class)
                || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), PreAuthorize.class);
    }
}
