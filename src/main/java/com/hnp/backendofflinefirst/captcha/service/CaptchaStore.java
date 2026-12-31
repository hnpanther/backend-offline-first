package com.hnp.backendofflinefirst.captcha.service;

import com.hnp.backendofflinefirst.captcha.domain.Captcha;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * The pictures that wait for their digits, in memory like the one-time codes: a restart only means a
 * new picture, and more than one instance would need a shared store (docs/roadmap.md §19).
 *
 * <p><b>Full never means refused.</b> At the start of a shift many tablets come from one address, so an
 * address over its share loses its own oldest picture, and the store as a whole does the same.
 */
@Component
class CaptchaStore {

    static final int VALID_SECONDS = 300;
    static final int MAX_WAITING = 10_000;
    static final int MAX_PER_ADDRESS = 200;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final LongSupplier clock;
    /** Oldest first, and all live equally long, so what has expired is always at the front. */
    private final Map<String, Captcha> waiting = new LinkedHashMap<>();
    private final Map<String, Integer> perAddress = new HashMap<>();

    @Autowired
    CaptchaStore() {
        this(System::currentTimeMillis);
    }

    CaptchaStore(LongSupplier clock) {
        this.clock = clock;
    }

    synchronized Captcha add(SignInChannel channel, String answer, String address) {
        dropExpired();
        String from = address == null ? "" : address;
        if (perAddress.getOrDefault(from, 0) >= MAX_PER_ADDRESS) {
            dropOldestOf(from);
        } else if (waiting.size() >= MAX_WAITING) {
            remove(waiting.keySet().iterator().next());
        }
        Captcha fresh = new Captcha(newId(), channel, answer, from, clock.getAsLong() + VALID_SECONDS * 1000L);
        waiting.put(fresh.id(), fresh);
        perAddress.merge(from, 1, Integer::sum);
        return fresh;
    }

    /** Hands a picture out once: it is gone before anybody compares, so one answer cannot open two sign-ins. */
    synchronized Optional<Captcha> take(String id, SignInChannel channel) {
        dropExpired();
        Captcha found = id == null ? null : waiting.get(id);
        if (found == null || found.channel() != channel) {
            return Optional.empty();
        }
        remove(id);
        return Optional.of(found);
    }

    synchronized int size() {
        return waiting.size();
    }

    private void dropExpired() {
        long now = clock.getAsLong();
        while (!waiting.isEmpty()) {
            Captcha oldest = waiting.values().iterator().next();
            if (now < oldest.expiresAt()) {
                return;
            }
            remove(oldest.id());
        }
    }

    private void dropOldestOf(String address) {
        for (Iterator<Captcha> all = waiting.values().iterator(); all.hasNext(); ) {
            Captcha captcha = all.next();
            if (captcha.address().equals(address)) {
                remove(captcha.id());
                return;
            }
        }
    }

    private void remove(String id) {
        Captcha gone = waiting.remove(id);
        perAddress.computeIfPresent(gone.address(), (address, count) -> count == 1 ? null : count - 1);
    }

    private static String newId() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
