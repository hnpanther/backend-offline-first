package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.security.LdapAuthenticationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Says out loud, on every boot, which settings are still the ones that ship in the repository.
 *
 * <h2>Why this exists</h2>
 *
 * <p>Every value it checks is deliberately convenient for a developer's first run and wrong for a
 * plant. The README lists them, and a list in a README is not a control: it is read once, by
 * whoever set the system up, and never again — including by the person who copies that host's
 * configuration to a second site a year later.
 *
 * <p>The one that matters most is the JWT secret. It is published in this repository, so a
 * deployment still using it can have a valid token for any user forged by anyone who can read
 * GitHub. Nothing else in the system helps: the token verifies, the session registry accepts it,
 * every permission check passes.
 *
 * <h2>Why it warns rather than refuses</h2>
 *
 * <p>Refusing to start would be the stronger control and the wrong one here. This application is
 * run locally with exactly these defaults many times a day, and a boot that fails on them makes
 * the check something to switch off rather than something to satisfy. A plant that is already
 * running must also never be prevented from restarting by a configuration rule that was fine
 * yesterday.
 *
 * <p>So it is loud instead: a bordered block at WARN, naming each finding and what to set. It
 * appears in the log file the operations team already collects, and it appears every single boot
 * until the configuration is fixed — which is the property a README does not have.
 *
 * <h2>Refusing, when a site asks for it (issue R-12)</h2>
 *
 * <p>A site that wants the stronger control sets {@code app.security.enforce-production-config=true}.
 * The application then refuses to start while any finding remains. It is off by default for the
 * reason above, and because the documented Windows install already selects a {@code prod}
 * profile: turning refusal on through that profile would stop running plants at their next
 * restart. The escape hatch is dated and logged at every start:
 * {@code app.security.accept-insecure-defaults-until=yyyy-MM-dd} starts anyway until the end of that
 * day, then refuses again.
 *
 * <p>The bootstrap administrator's password is checked by {@link ShippedAdminPasswordProbe}, which
 * owns the credential comparison, so this class only reports what it found.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@Slf4j
public class ProductionReadinessRunner implements ApplicationRunner {

    /** The value in {@code application.properties}. Matching it exactly is the whole check. */
    static final String SHIPPED_JWT_SECRET = "dev-only-change-me-use-long-random-secret-key!!";

    /**
     * Database passwords this repository publishes: the fallback in {@code application.properties}
     * and the PostgreSQL image's well-known default. Checking only {@code postgres} missed the
     * fallback, which is the value an unconfigured install actually runs on (issue R-12).
     */
    static final Set<String> SHIPPED_DATASOURCE_PASSWORDS = Set.of("offline_first_app", "postgres");

    /** HS256 needs 256 bits. {@code JwtService} refuses to start below this; this explains why. */
    static final int MIN_JWT_SECRET_BYTES = 32;

    private final String jwtSecret;
    private final String corsAllowedOrigins;
    private final boolean ldapEnabled;
    private final boolean ldapTrustSelfSigned;
    private final String ldapUrl;
    private final String datasourcePassword;
    private final ShippedAdminPasswordProbe adminPasswordProbe;
    private final boolean enforceProductionConfig;
    private final String acceptInsecureDefaultsUntil;

    public ProductionReadinessRunner(
            @Value("${app.auth.jwt.secret}") String jwtSecret,
            @Value("${app.cors.allowed-origins}") String corsAllowedOrigins,
            @Value("${app.auth.ldap.enabled:true}") boolean ldapEnabled,
            @Value("${app.auth.ldap.trust-self-signed:false}") boolean ldapTrustSelfSigned,
            @Value("${app.auth.ldap.url:}") String ldapUrl,
            @Value("${spring.datasource.password:}") String datasourcePassword,
            ShippedAdminPasswordProbe adminPasswordProbe,
            @Value("${app.security.enforce-production-config:false}") boolean enforceProductionConfig,
            @Value("${app.security.accept-insecure-defaults-until:}") String acceptInsecureDefaultsUntil) {
        this.jwtSecret = jwtSecret;
        this.corsAllowedOrigins = corsAllowedOrigins;
        this.ldapEnabled = ldapEnabled;
        this.ldapTrustSelfSigned = ldapTrustSelfSigned;
        this.ldapUrl = ldapUrl;
        this.datasourcePassword = datasourcePassword;
        this.adminPasswordProbe = adminPasswordProbe;
        this.enforceProductionConfig = enforceProductionConfig;
        this.acceptInsecureDefaultsUntil = acceptInsecureDefaultsUntil;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> findings = findings();
        findings.addAll(adminPasswordFindings());
        if (findings.isEmpty()) {
            log.info("Production readiness: no shipped defaults left in place.");
            return;
        }
        log.warn("""

                ***************************************************************
                *  CONFIGURATION STILL ON ITS SHIPPED DEFAULTS                *
                *  Fine for a developer's machine. Not for a plant.           *
                ***************************************************************
                {}
                See README — "Before production — the settings that must not stay as they ship".
                """, String.join(System.lineSeparator(), findings));
        enforce(findings, LocalDate.now());
    }

    private List<String> adminPasswordFindings() {
        List<String> usernames = adminPasswordProbe == null ? List.of() : adminPasswordProbe.flagShippedPasswords();
        if (usernames.isEmpty()) {
            return List.of();
        }
        return List.of("  - Administrator account(s) " + String.join(", ", usernames)
                + " still use the shipped bootstrap password. Sign in to the panel and choose a new "
                + "one; until then the panel offers only the password page.");
    }

    /**
     * Refuses to start when the site asked for it and has not waived it for today.
     *
     * @throws IllegalStateException to stop startup, naming what to change
     */
    void enforce(List<String> findings, LocalDate today) {
        if (!enforceProductionConfig || findings.isEmpty()) {
            return;
        }
        String waiver = acceptInsecureDefaultsUntil == null ? "" : acceptInsecureDefaultsUntil.trim();
        if (!waiver.isEmpty()) {
            LocalDate until;
            try {
                until = LocalDate.parse(waiver);
            } catch (DateTimeParseException e) {
                throw new IllegalStateException("app.security.accept-insecure-defaults-until must be a date "
                        + "(yyyy-MM-dd), not \"" + waiver + "\".", e);
            }
            if (!today.isAfter(until)) {
                log.warn("Starting with {} shipped default(s) because "
                        + "app.security.accept-insecure-defaults-until={} has not passed.", findings.size(), until);
                return;
            }
        }
        throw new IllegalStateException("Refusing to start: app.security.enforce-production-config=true and "
                + findings.size() + " shipped default(s) remain (listed above). Change them, or set "
                + "APP_SECURITY_ACCEPT_INSECURE_DEFAULTS_UNTIL=<yyyy-MM-dd> to start anyway until that day.");
    }

    /**
     * The findings, as lines. Package-private so a test can assert each rule on its own rather
     * than by scraping a log.
     */
    List<String> findings() {
        List<String> out = new ArrayList<>();

        if (SHIPPED_JWT_SECRET.equals(jwtSecret)) {
            out.add("  - APP_AUTH_JWT_SECRET is the value published in this repository. Anyone who "
                    + "can read it can forge a token for any user. Set at least "
                    + MIN_JWT_SECRET_BYTES + " bytes of real randomness, unique per environment.");
        } else if (jwtSecret != null && jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 64) {
            // Above JwtService's hard floor, below what a signing key should be. Worth saying;
            // not worth refusing, since it is a real choice somebody made.
            out.add("  - APP_AUTH_JWT_SECRET is shorter than 64 bytes. It is accepted, but a "
                    + "signing key should be longer than a password.");
        }

        if ("*".equals(corsAllowedOrigins == null ? null : corsAllowedOrigins.trim())) {
            out.add("  - APP_CORS_ALLOWED_ORIGINS is \"*\". Set the PWA's actual origin(s).");
        } else if (corsAllowedOrigins == null || corsAllowedOrigins.isBlank()) {
            // Reported, not corrected. An empty value produces an empty allow-list, which refuses
            // every cross-origin caller — right for a PWA served same-origin behind nginx, and the
            // behaviour a running plant already has, so changing it here would be a surprise in
            // the one direction nobody asked for. What it also does is strip the CORS headers from
            // 401 responses, and a tablet served from another origin then cannot tell an expired
            // session from an unreachable server. That is worth a line at every boot.
            out.add("  - APP_CORS_ALLOWED_ORIGINS is empty, so no cross-origin caller is allowed. "
                    + "Correct while the PWA is served same-origin behind nginx — but if it is "
                    + "ever served from another host, set its origin(s): with an empty list even "
                    + "the 401 carries no CORS headers, and the tablet cannot tell an expired "
                    + "session from a server it cannot reach.");
        }

        // Two different LDAP problems, and only one of them can be true at a time. A plaintext
        // URL has no certificate at all, so reporting "the certificate is not verified" for it
        // would send the reader looking for a truststore problem that does not exist — and the
        // plaintext finding is the more serious of the two anyway.
        if (ldapEnabled && isPlaintextLdap(ldapUrl)) {
            out.add("  - APP_AUTH_LDAP_URL is a plaintext ldap:// URL: the bind, including the "
                    + "user's Active Directory password, crosses the network unencrypted. Use "
                    + "ldaps:// (port 636) unless the domain controller genuinely offers no TLS."
                    + (ldapTrustSelfSigned
                            ? " APP_AUTH_LDAP_TRUST_SELF_SIGNED is also true, which does nothing "
                              + "on a plaintext URL — it only governs LDAPS certificates."
                            : ""));
        } else if (ldapEnabled && ldapTrustSelfSigned) {
            out.add("  - APP_AUTH_LDAP_TRUST_SELF_SIGNED is true while LDAP is enabled: neither the "
                    + "domain controller's certificate nor its name is verified, so the bind is "
                    + "interceptable. Set it false and pin the controllers' certificates with "
                    + "APP_AUTH_LDAP_TRUSTSTORE (see README, \"Active Directory (LDAP) authentication\").");
        }

        if (datasourcePassword != null && SHIPPED_DATASOURCE_PASSWORDS.contains(datasourcePassword)) {
            out.add("  - SPRING_DATASOURCE_PASSWORD is still \"" + datasourcePassword
                    + "\", a value published in this repository. Set a password of its own.");
        }

        return out;
    }

    /**
     * Any {@code ldap://} server in the list that is not {@code ldaps://}.
     *
     * <p>Order matters: {@code "ldaps://"} also starts with {@code "ldap"}, so LDAPS has to be
     * excluded explicitly rather than by a prefix test alone. The URL may name several servers
     * (spaces or commas, the same list {@code LdapAuthenticationService} hands JNDI), and one
     * plaintext entry among encrypted ones is enough: a login that fails over to it sends the
     * password in the clear. A blank or absent URL is not reported here — the service already
     * refuses that case by name, and a second message about it would be noise.
     */
    private static boolean isPlaintextLdap(String url) {
        String servers = LdapAuthenticationService.providerUrlOf(url);
        if (servers.isEmpty()) {
            return false;
        }
        for (String server : servers.split(" ")) {
            if (server.regionMatches(true, 0, "ldap://", 0, "ldap://".length())) {
                return true;
            }
        }
        return false;
    }
}
