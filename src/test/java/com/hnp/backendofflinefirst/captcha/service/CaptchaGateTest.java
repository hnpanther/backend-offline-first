package com.hnp.backendofflinefirst.captcha.service;

import com.hnp.backendofflinefirst.captcha.domain.Captcha;
import com.hnp.backendofflinefirst.captcha.domain.IssuedCaptcha;
import com.hnp.backendofflinefirst.captcha.image.CaptchaPainter;
import com.hnp.backendofflinefirst.captcha.service.CaptchaException.Reason;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.domain.SignInScope;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The rules of the picture, on a clock the test moves. */
class CaptchaGateTest {

    private final AppSettingsService settings = mock(AppSettingsService.class);
    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final CaptchaStore store = new CaptchaStore(now::get);
    private final AtomicReference<String> drawn = new AtomicReference<>();
    private final CaptchaPainter painter = mock(CaptchaPainter.class);
    private final CaptchaGate gate = new CaptchaGate(new CaptchaSettings(settings, true), store, painter);

    @BeforeEach
    void askedAtBothDoors() {
        when(settings.getLoginCaptchaScope()).thenReturn(SignInScope.BOTH);
        when(painter.paint(anyString())).thenAnswer(call -> {
            drawn.set(call.getArgument(0));
            return new byte[]{1};
        });
    }

    private static void refused(Reason reason, ThrowingCallable call) {
        assertThatExceptionOfType(CaptchaException.class).isThrownBy(call)
                .satisfies(e -> assertThat(e.reason()).isEqualTo(reason));
    }

    private static String wrong(String answer) {
        return answer.equals("00000") ? "00001" : "00000";
    }

    @Test
    void theRightDigitsPassOnceInAnyScript() {
        IssuedCaptcha picture = gate.issue(SignInChannel.PANEL, "10.0.0.1");
        StringBuilder persian = new StringBuilder(" ");
        drawn.get().chars().forEach(c -> persian.append((char) (c - '0' + '۰')));

        gate.check(SignInChannel.PANEL, picture.id(), persian.toString());
        refused(Reason.ENDED, () -> gate.check(SignInChannel.PANEL, picture.id(), drawn.get()));
    }

    @Test
    void aWrongAnswerUsesThePictureUp() {
        IssuedCaptcha picture = gate.issue(SignInChannel.PANEL, "10.0.0.1");
        refused(Reason.WRONG, () -> gate.check(SignInChannel.PANEL, picture.id(), wrong(drawn.get())));
        refused(Reason.ENDED, () -> gate.check(SignInChannel.PANEL, picture.id(), drawn.get()));
    }

    @Test
    void nothingTypedNoPictureOldPictureAndAnotherDoorsPicture() {
        refused(Reason.REQUIRED, () -> gate.check(SignInChannel.PANEL, null, "12345"));
        IssuedCaptcha blank = gate.issue(SignInChannel.PANEL, null);
        refused(Reason.REQUIRED, () -> gate.check(SignInChannel.PANEL, blank.id(), " "));
        refused(Reason.ENDED, () -> gate.check(SignInChannel.PANEL, "made-up", "12345"));

        IssuedCaptcha tablet = gate.issue(SignInChannel.TABLET, "10.0.0.1");
        refused(Reason.ENDED, () -> gate.check(SignInChannel.PANEL, tablet.id(), drawn.get()));
        gate.check(SignInChannel.TABLET, tablet.id(), drawn.get());

        IssuedCaptcha old = gate.issue(SignInChannel.PANEL, "10.0.0.1");
        now.addAndGet(CaptchaStore.VALID_SECONDS * 1000L);
        refused(Reason.ENDED, () -> gate.check(SignInChannel.PANEL, old.id(), drawn.get()));
        assertThat(store.size()).isZero();
    }

    @ParameterizedTest
    @EnumSource(SignInScope.class)
    void itIsAskedOnlyWhereItWasChosenAndOnlyWhileTheServerAllowsIt(SignInScope scope) {
        when(settings.getLoginCaptchaScope()).thenReturn(scope);
        CaptchaGate notAllowed = new CaptchaGate(new CaptchaSettings(settings, false), store, painter);
        for (SignInChannel channel : SignInChannel.values()) {
            boolean asked = scope == SignInScope.BOTH || scope.name().equals(channel.name());
            assertThat(gate.isAsked(channel)).isEqualTo(asked);
            if (asked) {
                refused(Reason.REQUIRED, () -> gate.check(channel, null, null));
            } else {
                gate.check(channel, null, null);
            }
            assertThat(notAllowed.isAsked(channel)).isFalse();
            notAllowed.check(channel, null, null);
        }
    }

    @Test
    void theChoiceIsNotSavedWhileTheServerDoesNotAllowIt() {
        assertThatThrownBy(() -> new CaptchaSettings(settings, false).save(SignInScope.PANEL, 1L))
                .isInstanceOf(IllegalArgumentException.class);
        verify(settings, never()).saveLoginCaptchaScope(any());
    }

    /** At the start of a shift many tablets share one address: somebody new is never the one refused. */
    @Test
    void aFloodDropsTheOldestPicturesAndRefusesNobody() {
        IssuedCaptcha neighbour = gate.issue(SignInChannel.TABLET, "10.0.0.2");
        String neighbourAnswer = drawn.get();
        IssuedCaptcha first = gate.issue(SignInChannel.TABLET, "10.0.0.1");
        IssuedCaptcha last = first;
        for (int i = 0; i < CaptchaStore.MAX_PER_ADDRESS; i++) {
            last = gate.issue(SignInChannel.TABLET, "10.0.0.1");
        }
        assertThat(store.size()).isEqualTo(CaptchaStore.MAX_PER_ADDRESS + 1);
        refused(Reason.ENDED, () -> gate.check(SignInChannel.TABLET, first.id(), "12345"));
        gate.check(SignInChannel.TABLET, last.id(), drawn.get());
        gate.check(SignInChannel.TABLET, neighbour.id(), neighbourAnswer);

        Captcha oldest = store.add(SignInChannel.PANEL, "11111", "one");
        for (int i = 0; i < CaptchaStore.MAX_WAITING; i++) {
            store.add(SignInChannel.PANEL, "22222", "address-" + i);
        }
        assertThat(store.size()).isEqualTo(CaptchaStore.MAX_WAITING);
        assertThat(store.take(oldest.id(), SignInChannel.PANEL)).isEmpty();
    }

    @Test
    void theDigitsAreLatinWhateverTheServersLanguage() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("fa-IR-u-nu-arabext"));
        try {
            gate.issue(SignInChannel.PANEL, "10.0.0.1");
            assertThat(drawn.get()).matches("[0-9]{5}");
        } finally {
            Locale.setDefault(before);
        }
    }
}
