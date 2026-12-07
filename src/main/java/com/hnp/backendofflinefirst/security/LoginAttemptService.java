package com.hnp.backendofflinefirst.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * In-memory failed-login throttle.
 * <p>
 * The main threat this closes isn't local BCrypt brute-force — it's an attacker using
 * repeated wrong-password attempts through this app to trip Active Directory's own
 * account-lockout policy against a real employee. {@link AppAuthenticationProvider} checks
 * {@link #remainingLockSeconds(String, String)} <em>before</em> calling
 * {@code LdapAuthenticationService}, so a locked username never reaches the domain controller.
 *
 * <h2>Two counters (issue B-06)</h2>
 *
 * <p>Keyed by username alone, five requests every fifteen minutes from anywhere kept any account
 * locked, the bootstrap {@code admin} included. Now:
 * <ul>
 *   <li>the <b>pair</b> (username, client address) locks after {@code max-attempts} (5): one
 *       address can lock a name only for itself;</li>
 *   <li>the <b>username</b> locks after {@code max-attempts-per-username} (50) from all addresses
 *       together: the backstop against a guess spread over many addresses, still well under the
 *       domain controller's own lockout.</li>
 * </ul>
 *
 * <p>A username nobody holds is counted and locked exactly like a real one, so the lock message no
 * longer tells a caller which usernames exist. The client address is the one
 * {@link ClientAddressResolver} vouches for; an empty address means it was not known.
 *
 * <h2>Bounded</h2>
 *
 * <p>Since unknown usernames are counted, anyone can add entries. Each map holds at most
 * {@code max-tracked} entries; past that, expired entries go first, then the oldest failure.
 * Evicting can only shorten a lock, never extend one.
 *
 * <p>In-memory and per-instance — matching {@code SessionRegistryImpl} / {@code WebSessionMetadataStore}'s
 * existing non-persistent pattern in this codebase. Resets on restart; that's acceptable for a
 * temporary throttle, not a permanent security record.
 * <p>
 * Every read recomputes lock state from the current clock rather than caching a "locked" flag, so
 * {@link #unlock} is always safe to call.
 */
@Component
public class LoginAttemptService {

    @Value("${app.auth.login-attempt.max-attempts}")
    private int maxAttempts;

    @Value("${app.auth.login-attempt.lock-minutes}")
    private int lockMinutes;

    @Value("${app.auth.login-attempt.max-attempts-per-username:50}")
    private int maxAttemptsPerUsername = 50;

    @Value("${app.auth.login-attempt.max-tracked:10000}")
    private int maxTracked = 10_000;

    /** Separates the username from the address in a pair key; it cannot occur in either. */
    private static final char PAIR_SEPARATOR = '\n';

    private final ConcurrentHashMap<String, Attempt> byPair = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Attempt> byUsername = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public LoginAttemptService() {
        this(System::currentTimeMillis);
    }

    /** Visible for tests — a fake clock lets lock-expiry be simulated without sleeping. */
    LoginAttemptService(LongSupplier clock) {
        this.clock = clock;
    }

    /** A failure whose client address is not known. */
    public void recordFailure(String username) {
        recordFailure(username, "");
    }

    public void recordFailure(String username, String clientAddress) {
        long now = clock.getAsLong();
        String display = displayName(username);
        String address = address(clientAddress);
        count(byPair, pairKey(username, address), display, address, now);
        count(byUsername, key(username), display, "", now);
    }

    public void recordSuccess(String username) {
        unlock(username);
    }

    /** A correct password: the counters for this name and this address start again. */
    public void recordSuccess(String username, String clientAddress) {
        byPair.remove(pairKey(username, address(clientAddress)));
        byUsername.remove(key(username));
    }

    /**
     * Admin-triggered early unlock: every address's counter for this username, and the username's
     * own. Safe to call at any time, including after the lock has already expired naturally.
     */
    public void unlock(String username) {
        String prefix = key(username) + PAIR_SEPARATOR;
        byPair.keySet().removeIf(pair -> pair.startsWith(prefix));
        byUsername.remove(key(username));
    }

    public boolean isLocked(String username) {
        return remainingLockSeconds(username) > 0;
    }

    /**
     * Seconds until this username is unlocked from every address, or 0: the administrator's
     * question. A sign-in asks {@link #remainingLockSeconds(String, String)} instead.
     */
    public long remainingLockSeconds(String username) {
        long now = clock.getAsLong();
        String prefix = key(username) + PAIR_SEPARATOR;
        long longest = remainingLockSeconds(byUsername.get(key(username)), maxAttemptsPerUsername, now);
        for (Map.Entry<String, Attempt> entry : byPair.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                longest = Math.max(longest, remainingLockSeconds(entry.getValue(), maxAttempts, now));
            }
        }
        return longest;
    }

    /** Seconds until the lock clears for this username from this address, or 0. */
    public long remainingLockSeconds(String username, String clientAddress) {
        long now = clock.getAsLong();
        long pair = remainingLockSeconds(byPair.get(pairKey(username, address(clientAddress))), maxAttempts, now);
        long user = remainingLockSeconds(byUsername.get(key(username)), maxAttemptsPerUsername, now);
        return Math.max(pair, user);
    }

    /**
     * Admin view of everyone with at least one recent failure, one row per (username, address),
     * plus one row per username past its own ceiling. Entries whose lock window has fully elapsed
     * are left out; they're indistinguishable from "no recent failures".
     */
    public List<Status> snapshot() {
        long now = clock.getAsLong();
        List<Status> result = new ArrayList<>();
        for (Attempt attempt : byPair.values()) {
            if (attempt.isStale(now, lockMinutes)) {
                continue;
            }
            long remaining = remainingLockSeconds(attempt, maxAttempts, now);
            result.add(new Status(attempt.displayUsername(), attempt.clientAddress(), attempt.count(), maxAttempts,
                    remaining > 0, remaining, attempt.lastFailureAt()));
        }
        for (Attempt attempt : byUsername.values()) {
            long remaining = remainingLockSeconds(attempt, maxAttemptsPerUsername, now);
            if (remaining > 0) {
                result.add(new Status(attempt.displayUsername(), "", attempt.count(), maxAttemptsPerUsername,
                        true, remaining, attempt.lastFailureAt()));
            }
        }
        return result;
    }

    private void count(ConcurrentHashMap<String, Attempt> map, String key, String display, String address, long now) {
        map.compute(key, (k, existing) -> existing == null || existing.isStale(now, lockMinutes)
                ? new Attempt(display, address, 1, now)
                : new Attempt(display, address, existing.count() + 1, now));
        if (map.size() > maxTracked) {
            evict(map, now);
        }
    }

    /** Expired entries first; if that is not enough, the oldest failures. */
    private void evict(ConcurrentHashMap<String, Attempt> map, long now) {
        map.values().removeIf(attempt -> attempt.isStale(now, lockMinutes));
        int excess = map.size() - maxTracked;
        if (excess <= 0) {
            return;
        }
        map.entrySet().stream()
                .sorted(Comparator.comparingLong(entry -> entry.getValue().lastFailureAt()))
                .limit(excess)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(map::remove);
    }

    private long remainingLockSeconds(Attempt attempt, int threshold, long now) {
        if (attempt == null || attempt.count() < threshold) {
            return 0;
        }
        long remainingMs = attempt.lastFailureAt() + lockMinutes * 60_000L - now;
        return remainingMs > 0 ? (remainingMs + 999) / 1000 : 0;
    }

    private static String key(String username) {
        return username == null ? "" : username.trim().toLowerCase();
    }

    private static String pairKey(String username, String address) {
        return key(username) + PAIR_SEPARATOR + address;
    }

    private static String address(String clientAddress) {
        return clientAddress == null ? "" : clientAddress.trim();
    }

    private static String displayName(String username) {
        return username == null ? "" : username.trim();
    }

    private record Attempt(String displayUsername, String clientAddress, int count, long lastFailureAt) {
        boolean isStale(long now, int lockMinutes) {
            return now - lastFailureAt > lockMinutes * 60_000L;
        }
    }

    /**
     * Read-only admin view of one counter. {@code clientAddress} is empty for a username's own
     * ceiling, and for a failure whose address was not known.
     */
    public record Status(String username, String clientAddress, int failureCount, int maxAttempts,
                         boolean locked, long remainingLockSeconds, long lastFailureAt) {

        /** e.g. "3 دقیقه" — used by the admin login-attempts page. */
        public String remainingLockMinutesDisplay() {
            long minutes = (remainingLockSeconds + 59) / 60;
            return minutes + " دقیقه";
        }
    }
}
