package com.hnp.backendofflinefirst.captcha.service;

import com.hnp.backendofflinefirst.captcha.domain.Captcha;
import com.hnp.backendofflinefirst.captcha.domain.IssuedCaptcha;
import com.hnp.backendofflinefirst.captcha.image.CaptchaPainter;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.domain.TypedDigits;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * The picture before the password. It slows down whoever tries one common password on many names, which
 * no failed-password counter sees; it does not stop a program that reads digits.
 *
 * <p>Always asked before the password is looked at, so a wrong picture is no failed attempt: it locks
 * nobody and never reaches the directory.
 */
@Service
@RequiredArgsConstructor
public class CaptchaGate {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final CaptchaSettings settings;
    private final CaptchaStore store;
    private final CaptchaPainter painter;

    public boolean isAsked(SignInChannel channel) {
        return settings.isAskedAt(channel);
    }

    public IssuedCaptcha issue(SignInChannel channel, String address) {
        // The root locale: a server set to Persian would format Persian digits.
        String answer = String.format(Locale.ROOT, "%05d", RANDOM.nextInt(100_000));
        byte[] png = painter.paint(answer);
        Captcha waiting = store.add(channel, answer, address);
        return new IssuedCaptcha(waiting.id(), png, CaptchaStore.VALID_SECONDS);
    }

    /** Does nothing where the picture is not asked. A picture is used up by any answer. */
    public void check(SignInChannel channel, String id, String typed) {
        if (!isAsked(channel)) {
            return;
        }
        if (id == null || id.isBlank() || typed == null || typed.isBlank()) {
            store.take(id, channel);
            throw new CaptchaException(CaptchaException.Reason.REQUIRED);
        }
        Captcha waiting = store.take(id, channel)
                .orElseThrow(() -> new CaptchaException(CaptchaException.Reason.ENDED));
        if (!TypedDigits.match(waiting.answer(), typed)) {
            throw new CaptchaException(CaptchaException.Reason.WRONG);
        }
    }
}
