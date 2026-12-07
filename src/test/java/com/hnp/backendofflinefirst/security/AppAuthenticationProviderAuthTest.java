package com.hnp.backendofflinefirst.security;

import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.entity.UserAuthType;
import com.hnp.backendofflinefirst.security.LdapAuthenticationService.BindResult;
import com.hnp.backendofflinefirst.support.TestPrincipals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppAuthenticationProviderAuthTest {

    @Mock UserDetailsService userDetailsService;
    @Mock PasswordEncoder passwordEncoder;
    @Mock LdapAuthenticationService ldapAuthenticationService;
    @Mock LoginAttemptService loginAttemptService;

    AppAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        provider = new AppAuthenticationProvider(
                userDetailsService, passwordEncoder, ldapAuthenticationService, loginAttemptService, null);
    }

    @Test
    void localUserAuthenticatesWithBcrypt() {
        User user = user("alice", UserAuthType.LOCAL, "hash");
        when(userDetailsService.loadUserByUsername("alice")).thenReturn(principal(user));
        when(passwordEncoder.matches("secret", "hash")).thenReturn(true);

        var auth = provider.authenticate(token("alice", "secret"));

        assertThat(auth.getPrincipal()).isInstanceOf(AppUserDetails.class);
        verify(ldapAuthenticationService, never()).bind(anyString(), any());
    }

    @Test
    void activeDirectoryUserAuthenticatesViaLdap() {
        User user = user("h.nikouei", UserAuthType.ACTIVE_DIRECTORY, "unused");
        when(userDetailsService.loadUserByUsername("h.nikouei")).thenReturn(principal(user));
        when(ldapAuthenticationService.bind("h.nikouei", "ad-pass")).thenReturn(BindResult.AUTHENTICATED);

        provider.authenticate(token("h.nikouei", "ad-pass"));

        verify(passwordEncoder, never()).matches(anyString(), anyString());
        verify(loginAttemptService).recordSuccess("h.nikouei", "");
    }

    @Test
    void hybridUserPrefersLocalPassword() {
        User user = user("bob", UserAuthType.HYBRID, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("local", "hash")).thenReturn(true);

        provider.authenticate(token("bob", "local"));

        verify(ldapAuthenticationService, never()).bind(anyString(), any());
    }

    @Test
    void hybridUserFallsBackToLdapWhenLocalFails() {
        User user = user("bob", UserAuthType.HYBRID, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("ad-pass", "hash")).thenReturn(false);
        when(ldapAuthenticationService.bind("bob", "ad-pass")).thenReturn(BindResult.AUTHENTICATED);

        provider.authenticate(token("bob", "ad-pass"));

        verify(ldapAuthenticationService).bind("bob", "ad-pass");
        verify(loginAttemptService).recordSuccess("bob", "");
    }

    @Test
    void loginNormalizesUsernameWithDomain() {
        User user = user("h.nikouei", UserAuthType.ACTIVE_DIRECTORY, "unused");
        when(userDetailsService.loadUserByUsername("h.nikouei")).thenReturn(principal(user));
        when(ldapAuthenticationService.bind(eq("h.nikouei"), anyString())).thenReturn(BindResult.AUTHENTICATED);

        provider.authenticate(token("h.nikouei@site.local", "pw"));

        verify(userDetailsService).loadUserByUsername("h.nikouei");
    }

    @Test
    void badCredentialsWhenAllChecksFail() {
        User user = user("bob", UserAuthType.HYBRID, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        when(ldapAuthenticationService.bind("bob", "wrong")).thenReturn(BindResult.REJECTED);

        assertThatThrownBy(() -> provider.authenticate(token("bob", "wrong")))
                .isInstanceOf(BadCredentialsException.class);
        verify(loginAttemptService).recordFailure("bob", "");
    }

    @Test
    void failedLoginRecordsAttemptOnThrottle() {
        User user = user("bob", UserAuthType.LOCAL, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);

        assertThatThrownBy(() -> provider.authenticate(token("bob", "wrong")))
                .isInstanceOf(BadCredentialsException.class);

        verify(loginAttemptService).recordFailure("bob", "");
    }

    @Test
    void successfulLoginResetsThrottle() {
        User user = user("bob", UserAuthType.LOCAL, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("secret", "hash")).thenReturn(true);

        provider.authenticate(token("bob", "secret"));

        verify(loginAttemptService).recordSuccess("bob", "");
    }

    @Test
    void lockedUsernameIsRejectedBeforeTouchingLdapOrPasswordEncoder() {
        when(loginAttemptService.remainingLockSeconds("h.nikouei", "")).thenReturn(300L);

        assertThatThrownBy(() -> provider.authenticate(token("h.nikouei", "ad-pass")))
                .isInstanceOf(LockedException.class);

        // Since issue B-06 the lock is checked before the account is even looked up.
        verify(userDetailsService, never()).loadUserByUsername(anyString());
        verify(ldapAuthenticationService, never()).bind(anyString(), any());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    // -- the directory being down ----------------------------------------------------------

    /**
     * The case the whole design protects: a HYBRID account with a correct local password signs
     * in while Active Directory is unreachable — and without the directory ever being asked,
     * because the local password is checked first. Stubbed to say "unavailable" so the test
     * would notice if the order were ever reversed.
     */
    @Test
    void hybridLocalPasswordWorksWhileTheDirectoryIsDown() {
        User user = user("bob", UserAuthType.HYBRID, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("local", "hash")).thenReturn(true);
        lenient().when(ldapAuthenticationService.bind(anyString(), any())).thenReturn(BindResult.UNAVAILABLE);

        var auth = provider.authenticate(token("bob", "local"));

        assertThat(auth.isAuthenticated()).isTrue();
        verify(ldapAuthenticationService, never()).bind(anyString(), any());
        verify(loginAttemptService).recordSuccess("bob", "");
    }

    /**
     * Stronger than "unavailable": the directory client <em>throws</em>. The service is written
     * never to, but a defect there must still not cost an administrator their local login, and
     * for an account that does need the directory it must surface as an outage, not as a 500.
     */
    @Test
    void hybridLocalPasswordWorksEvenIfTheDirectoryClientThrows() {
        User user = user("bob", UserAuthType.HYBRID, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("local", "hash")).thenReturn(true);
        lenient().when(ldapAuthenticationService.bind(anyString(), any()))
                .thenThrow(new IllegalStateException("socket factory exploded"));

        var auth = provider.authenticate(token("bob", "local"));

        assertThat(auth.isAuthenticated()).isTrue();
    }

    @Test
    void aDirectoryClientThatThrowsIsAnOutageNotAServerError() {
        User user = user("h.nikouei", UserAuthType.ACTIVE_DIRECTORY, "unused");
        when(userDetailsService.loadUserByUsername("h.nikouei")).thenReturn(principal(user));
        when(ldapAuthenticationService.bind("h.nikouei", "ad-pass"))
                .thenThrow(new IllegalStateException("socket factory exploded"));

        assertThatThrownBy(() -> provider.authenticate(token("h.nikouei", "ad-pass")))
                .isInstanceOf(AuthenticationServiceException.class)
                .isNotInstanceOf(InternalAuthenticationServiceException.class)
                .hasMessage(AppAuthenticationProvider.DIRECTORY_UNAVAILABLE);
    }

    /**
     * An ACTIVE_DIRECTORY account during an outage: told the directory is unreachable, not that
     * the password is wrong — and not charged a failed attempt, because no password was tested.
     */
    @Test
    void activeDirectoryUserGetsAnOutageNotBadCredentialsAndIsNotThrottled() {
        User user = user("h.nikouei", UserAuthType.ACTIVE_DIRECTORY, "unused");
        when(userDetailsService.loadUserByUsername("h.nikouei")).thenReturn(principal(user));
        when(ldapAuthenticationService.bind("h.nikouei", "ad-pass")).thenReturn(BindResult.UNAVAILABLE);

        assertThatThrownBy(() -> provider.authenticate(token("h.nikouei", "ad-pass")))
                .isInstanceOf(AuthenticationServiceException.class)
                .hasMessage(AppAuthenticationProvider.DIRECTORY_UNAVAILABLE);

        verify(loginAttemptService, never()).recordFailure(anyString(), anyString());
        verify(loginAttemptService, never()).recordSuccess(anyString(), anyString());
    }

    /**
     * A HYBRID account whose local password did not match, during an outage: the same message,
     * so the operator knows to use the local password — but the local hash <em>was</em> tested
     * and refused, which is exactly what an attacker probing through the outage would be doing,
     * so that attempt still counts.
     */
    @Test
    void hybridWrongLocalPasswordDuringAnOutageIsReportedAsOutageButStillCounted() {
        User user = user("bob", UserAuthType.HYBRID, "hash");
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(passwordEncoder.matches("not-the-local-one", "hash")).thenReturn(false);
        when(ldapAuthenticationService.bind("bob", "not-the-local-one")).thenReturn(BindResult.UNAVAILABLE);

        assertThatThrownBy(() -> provider.authenticate(token("bob", "not-the-local-one")))
                .isInstanceOf(AuthenticationServiceException.class)
                .hasMessage(AppAuthenticationProvider.DIRECTORY_UNAVAILABLE);

        verify(loginAttemptService).recordFailure("bob", "");
    }

    /** The directory answering "no" is a wrong password, whatever the sub-code was. */
    @Test
    void activeDirectoryRefusalIsBadCredentialsAndCounted() {
        User user = user("h.nikouei", UserAuthType.ACTIVE_DIRECTORY, "unused");
        when(userDetailsService.loadUserByUsername("h.nikouei")).thenReturn(principal(user));
        when(ldapAuthenticationService.bind("h.nikouei", "wrong")).thenReturn(BindResult.REJECTED);

        assertThatThrownBy(() -> provider.authenticate(token("h.nikouei", "wrong")))
                .isInstanceOf(BadCredentialsException.class);

        verify(loginAttemptService).recordFailure("h.nikouei", "");
    }

    /**
     * A row with no local hash at all — possible after an auth-type change by hand — must not
     * reach the encoder, whose answer to a null is encoder-specific, and must simply not match.
     */
    @Test
    void aMissingLocalHashNeverMatchesAndNeverReachesTheEncoder() {
        User user = user("bob", UserAuthType.HYBRID, null);
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));
        when(ldapAuthenticationService.bind("bob", "anything")).thenReturn(BindResult.REJECTED);

        assertThatThrownBy(() -> provider.authenticate(token("bob", "anything")))
                .isInstanceOf(BadCredentialsException.class);

        verify(passwordEncoder, never()).matches(anyString(), any());
    }

    // -- the clock not answering what the response refuses to --------------------------------

    /**
     * A username nobody holds costs a password comparison, so that the refusal takes as long as
     * a wrong password for an account that exists.
     *
     * <p>Asserted on the comparison rather than with a stopwatch: timing a BCrypt round inside a
     * unit test measures the build machine's mood, while "was a hash compared" is the property
     * that actually closes the oracle, and is the thing a later refactor would quietly remove.
     *
     * <p>What the oracle was worth: {@link LoginAttemptService} locks <b>by username</b>, so a
     * caller who can separate real usernames from invented ones can lock out every operator on a
     * shift with five requests each — no password guessing involved.
     */
    @Test
    void aUsernameNobodyHoldsStillPaysForAPasswordComparison() {
        when(userDetailsService.loadUserByUsername("ghost"))
                .thenThrow(new UsernameNotFoundException("کاربر یافت نشد: ghost"));

        assertThatThrownBy(() -> provider.authenticate(token("ghost", "whatever")))
                .isInstanceOf(BadCredentialsException.class);

        verify(passwordEncoder).encode(anyString());
        verify(passwordEncoder).matches(eq("whatever"), any());
        // Issue B-06: an invented name is counted like a real one, so a lock no longer separates
        // the two. The throttle's maps are bounded (LoginAttemptServiceTest), so typing names
        // cannot grow them without limit.
        verify(loginAttemptService).recordFailure("ghost", "");
    }

    /** Issue B-06: a lock is checked before the account is looked up, for any username. */
    @Test
    void aLockedNameIsRefusedBeforeTheAccountIsLookedUp() {
        when(loginAttemptService.remainingLockSeconds("ghost", "")).thenReturn(120L);

        assertThatThrownBy(() -> provider.authenticate(token("ghost", "whatever")))
                .isInstanceOf(LockedException.class);

        verify(userDetailsService, never()).loadUserByUsername(anyString());
    }

    /**
     * A deactivated account pays for one too.
     *
     * <p>Spring's own {@code preAuthenticationChecks} reads {@code AppUserDetails.isEnabled()} and
     * refuses a deactivated account <em>before</em> {@code additionalAuthenticationChecks} is
     * reached, so the equaliser cannot live there. Left alone, it would have been the only fast
     * answer remaining — which is the same oracle, one account at a time.
     */
    @Test
    void aDeactivatedAccountAlsoPaysForAPasswordComparison() {
        User user = user("bob", UserAuthType.LOCAL, "hash");
        user.setActive(false);
        when(userDetailsService.loadUserByUsername("bob")).thenReturn(principal(user));

        assertThatThrownBy(() -> provider.authenticate(token("bob", "pw")))
                .isInstanceOf(DisabledException.class);

        verify(passwordEncoder).matches(eq("pw"), any());
        verify(loginAttemptService).recordFailure("bob", "");
    }

    @Test
    void aUsernameOnItsWayIntoALogLineCannotForgeASecondLine() {
        assertThat(AppAuthenticationProvider.forLog("oper\nWARN  forged line"))
                .isEqualTo("oper?WARN  forged line");
        assertThat(AppAuthenticationProvider.forLog("  h.nikouei  ")).isEqualTo("h.nikouei");
        assertThat(AppAuthenticationProvider.forLog(null)).isEqualTo("<blank>");
        assertThat(AppAuthenticationProvider.forLog("x".repeat(200))).hasSize(65);
    }

    private static UsernamePasswordAuthenticationToken token(String username, String password) {
        return new UsernamePasswordAuthenticationToken(username, password);
    }

    private static User user(String username, UserAuthType authType, String hash) {
        User user = new User();
        user.setId(1L);
        user.setUsername(username);
        user.setPersonnelCode("PC-" + java.util.UUID.randomUUID());
        user.setAuthType(authType);
        user.setPasswordHash(hash);
        user.setActive(true);
        return user;
    }

    private static AppUserDetails principal(User user) {
        return TestPrincipals.of(user, Set.of("OPERATOR"), Set.of());
    }
}
