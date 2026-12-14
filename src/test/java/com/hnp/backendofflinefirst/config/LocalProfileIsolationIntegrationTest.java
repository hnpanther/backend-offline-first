package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «local» is the default profile (application.properties, 2026-12-14), so a developer's IDE run reads
 * the gitignored {@code application-local.properties} with no setting. That file is copied to
 * {@code target/classes}, where the tests run too — so this pins the one thing that keeps it out of
 * them: an active profile replaces the default, and the suite's profile is «test». If a test class
 * ever runs without it, it would read a developer's database URL, credential key and allow-list.
 */
class LocalProfileIsolationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private Environment environment;

    @Test
    void theTestProfileReplacesTheLocalDefault() {
        assertThat(environment.getActiveProfiles()).containsExactly("test");
        assertThat(environment.getDefaultProfiles()).containsExactly("local");
        // The test key from application-test.properties, never a developer's.
        assertThat(environment.getProperty("app.outbound.secrets-key"))
                .isEqualTo("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
    }
}
