package com.hnp.backendofflinefirst.otp.service;

import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;
import com.hnp.backendofflinefirst.otp.domain.OtpChannel;
import com.hnp.backendofflinefirst.otp.domain.OtpContact;
import com.hnp.backendofflinefirst.otp.service.OtpSignInException.Reason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The step between a right password and a session, for the people it is switched on for.
 *
 * <p>A code is six digits, lives {@link #VALID_MINUTES} minutes, opens one sign-in once, and dies
 * after {@link #MAX_TRIES} wrong answers. One person has one awaited code per channel; a new one ends
 * the one before it. {@link #MAX_PER_HOUR} bounds the messages an account can cause, and with the
 * tries bounds guessing.
 *
 * <p>Everything here is in memory, like the panel's sessions and the failed-password counters: a code
 * is never at rest, and a restart only means signing in again. More than one instance would need a
 * shared store (docs/roadmap.md §19).
 *
 * <p>A message that cannot be sent refuses the sign-in. There is no way round the code but the setting.
 */
@Service
@Slf4j
public class OtpSignIn {

    public static final int VALID_MINUTES = 2;
    static final int MAX_TRIES = 5;
    static final int MAX_PER_HOUR = 10;
    static final long RESEND_AFTER_MS = 60_000L;
    private static final long HOUR_MS = 3_600_000L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OtpSettingsService settings;
    private final OtpSender sender;
    private final LongSupplier clock;

    /** Both guarded by {@code this}. A send is never made while it is held. */
    private final Map<String, Awaited> awaited = new HashMap<>();
    private final Map<Long, Deque<Long>> sentTimes = new HashMap<>();

    @Autowired
    public OtpSignIn(OtpSettingsService settings, OtpSender sender) {
        this(settings, sender, System::currentTimeMillis);
    }

    OtpSignIn(OtpSettingsService settings, OtpSender sender, LongSupplier clock) {
        this.settings = settings;
        this.sender = sender;
        this.clock = clock;
    }

    private static final class Awaited {
        private OtpChallenge challenge;
        private String otpCode;
        private int tries;
    }

    /** Whether this person's password is not the last step now. */
    public boolean isRequiredFor(User user) {
        return user.isOtpEnabled() && settings.isEnabled();
    }

    /** After a right password: sends a code and answers what to ask for it with. */
    public OtpChallenge start(User user, OtpChannel channel, Long deviceId) {
        long slot = reserve(user.getId());
        String otpCode = newCode();
        sendOrGiveBack(user, otpCode, slot);
        long now = clock.getAsLong();
        Awaited fresh = new Awaited();
        fresh.otpCode = otpCode;
        fresh.challenge = new OtpChallenge(newId(), channel, user.getId(), deviceId, OtpContact.masked(user),
                now + VALID_MINUTES * 60_000L, now + RESEND_AFTER_MS);
        synchronized (this) {
            awaited.values().removeIf(other -> other.challenge.userId() == user.getId() && other.challenge.channel() == channel);
            awaited.put(fresh.challenge.id(), fresh);
        }
        return fresh.challenge;
    }

    /** Another code for the same sign-in; the one before it stops working. */
    public OtpChallenge resend(String id, OtpChannel channel, User user) {
        OtpChallenge before;
        long slot;
        synchronized (this) {
            Awaited waiting = require(id, channel);
            before = waiting.challenge;
            if (before.userId() != user.getId()) {
                throw OtpSignInException.ended();
            }
            if (clock.getAsLong() < before.resendAt()) {
                throw new OtpSignInException(Reason.TOO_SOON);
            }
            slot = reserve(user.getId());
            // Stands while the message is on its way: a second press waits, and the sign-in does not expire.
            waiting.challenge = renewed(before);
        }
        String otpCode = newCode();
        try {
            sendOrGiveBack(user, otpCode, slot);
        } catch (RuntimeException e) {
            // Whatever went wrong, no code left: the first one keeps its own time (issue R-62).
            synchronized (this) {
                Awaited waiting = awaited.get(id);
                if (waiting != null) {
                    waiting.challenge = before;
                }
            }
            throw e;
        }
        synchronized (this) {
            Awaited waiting = require(id, channel);
            waiting.otpCode = otpCode;
            waiting.tries = 0;
            waiting.challenge = renewed(before);
            return waiting.challenge;
        }
    }

    /** The awaited sign-in, for the page that asks for its code. */
    public synchronized OtpChallenge find(String id, OtpChannel channel) {
        return require(id, channel).challenge;
    }

    /** Ends the sign-in and answers whose it was, when the code is right. */
    public synchronized OtpChallenge verify(String id, OtpChannel channel, String typed) {
        Awaited waiting = require(id, channel);
        if (!sameCode(waiting.otpCode, typed)) {
            waiting.tries++;
            log.warn("Wrong one-time code for user {} ({}), try {} of {}", waiting.challenge.userId(), channel, waiting.tries, MAX_TRIES);
            if (waiting.tries >= MAX_TRIES) {
                awaited.remove(id);
                throw new OtpSignInException(Reason.ENDED);
            }
            throw new OtpSignInException(Reason.WRONG_CODE);
        }
        awaited.remove(id);
        return waiting.challenge;
    }

    private Awaited require(String id, OtpChannel channel) {
        long now = clock.getAsLong();
        awaited.values().removeIf(other -> now >= other.challenge.expiresAt());
        Awaited waiting = id == null ? null : awaited.get(id);
        if (waiting == null || waiting.challenge.channel() != channel) {
            throw new OtpSignInException(Reason.ENDED);
        }
        return waiting;
    }

    /** Counts a message before it is sent, so ten at once cannot all pass. */
    private synchronized long reserve(long userId) {
        long now = clock.getAsLong();
        sentTimes.values().forEach(times -> times.removeIf(at -> at <= now - HOUR_MS));
        sentTimes.values().removeIf(Deque::isEmpty);
        Deque<Long> times = sentTimes.computeIfAbsent(userId, key -> new ArrayDeque<>());
        if (times.size() >= MAX_PER_HOUR) {
            throw new OtpSignInException(Reason.LIMITED);
        }
        times.addLast(now);
        return now;
    }

    /** A message the receiver never took does not count: the hour after an outage would lock people out. */
    private void sendOrGiveBack(User user, String otpCode, long slot) {
        boolean sent = false;
        try {
            sent = sender.send(user, otpCode, VALID_MINUTES) == null;
        } finally {
            if (!sent) {
                synchronized (this) {
                    Deque<Long> times = sentTimes.get(user.getId());
                    if (times != null) {
                        times.removeLastOccurrence(slot);
                    }
                }
            }
        }
        if (!sent) {
            throw new OtpSignInException(Reason.NOT_SENT);
        }
    }

    private OtpChallenge renewed(OtpChallenge c) {
        long now = clock.getAsLong();
        return new OtpChallenge(c.id(), c.channel(), c.userId(), c.deviceId(), c.sentTo(),
                now + VALID_MINUTES * 60_000L, now + RESEND_AFTER_MS);
    }

    private static String newCode() {
        return "%06d".formatted(RANDOM.nextInt(1_000_000));
    }

    private static String newId() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Digits of any script count as typed; spaces around or between them do not. */
    private static boolean sameCode(String expected, String typed) {
        StringBuilder digits = new StringBuilder();
        if (typed != null && typed.length() <= 32) {
            typed.codePoints().filter(c -> !Character.isWhitespace(c)).forEach(c -> {
                int digit = Character.digit(c, 10);
                digits.append(digit < 0 ? "x" : Integer.toString(digit));
            });
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                digits.toString().getBytes(StandardCharsets.UTF_8));
    }
}
