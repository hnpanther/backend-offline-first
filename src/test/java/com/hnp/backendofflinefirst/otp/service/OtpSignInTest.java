package com.hnp.backendofflinefirst.otp.service;

import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.otp.service.OtpSignInException.Reason;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The rules of a one-time code, on a clock the test moves. */
class OtpSignInTest {

    private final OtpSettingsService settings = mock(OtpSettingsService.class);
    private final OtpSender sender = mock(OtpSender.class);
    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final List<String> sent = new ArrayList<>();
    private final OtpSignIn signIn = new OtpSignIn(settings, sender, now::get);
    private final User ali = user(7L);

    @BeforeEach
    void theReceiverTakesEveryMessage() {
        when(sender.send(any(), anyString(), anyInt())).thenAnswer(call -> {
            sent.add(call.getArgument(1));
            return null;
        });
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setPhoneNumber("09121234567");
        return user;
    }

    private static void refused(Reason reason, ThrowingCallable call) {
        assertThatExceptionOfType(OtpSignInException.class).isThrownBy(call)
                .satisfies(e -> assertThat(e.reason()).isEqualTo(reason));
    }

    private static String otherThan(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }

    @Test
    void theCodeOpensTheSignInOnceAndOnlyWhereItWasAskedFor() {
        OtpChallenge waiting = signIn.start(ali, SignInChannel.TABLET, 12L);
        assertThat(sent).singleElement().asString().matches("\\d{6}");

        refused(Reason.ENDED, () -> signIn.verify(waiting.id(), SignInChannel.PANEL, sent.get(0)));
        assertThat(signIn.verify(waiting.id(), SignInChannel.TABLET, sent.get(0)))
                .satisfies(done -> assertThat(done.userId()).isEqualTo(7L))
                .satisfies(done -> assertThat(done.deviceId()).isEqualTo(12L));
        refused(Reason.ENDED, () -> signIn.verify(waiting.id(), SignInChannel.TABLET, sent.get(0)));
    }

    @Test
    void persianDigitsAndSpacesAreTheSameCode() {
        OtpChallenge waiting = signIn.start(ali, SignInChannel.PANEL, null);
        StringBuilder persian = new StringBuilder(" ");
        sent.get(0).chars().forEach(c -> persian.append((char) (c - '0' + '۰')));
        persian.insert(4, ' ');
        assertThat(signIn.verify(waiting.id(), SignInChannel.PANEL, persian.toString()).userId()).isEqualTo(7L);
    }

    @Test
    void theFifthWrongCodeEndsTheSignInAndTheRightOneIsThenTooLate() {
        OtpChallenge waiting = signIn.start(ali, SignInChannel.PANEL, null);
        String wrong = otherThan(sent.get(0));
        for (int i = 1; i < OtpSignIn.MAX_TRIES; i++) {
            refused(Reason.WRONG_CODE, () -> signIn.verify(waiting.id(), SignInChannel.PANEL, wrong));
        }
        refused(Reason.ENDED, () -> signIn.verify(waiting.id(), SignInChannel.PANEL, null));
        refused(Reason.ENDED, () -> signIn.verify(waiting.id(), SignInChannel.PANEL, sent.get(0)));
    }

    @Test
    void anExpiredCodeAndTheCodeOfAnOlderSignInDoNotWork() {
        OtpChallenge first = signIn.start(ali, SignInChannel.PANEL, null);
        OtpChallenge second = signIn.start(ali, SignInChannel.PANEL, null);
        refused(Reason.ENDED, () -> signIn.verify(first.id(), SignInChannel.PANEL, sent.get(0)));

        now.set(second.expiresAt());
        refused(Reason.ENDED, () -> signIn.verify(second.id(), SignInChannel.PANEL, sent.get(1)));
    }

    @Test
    void aSignInOnTheTabletDoesNotEndTheOneOnThePanel() {
        OtpChallenge panel = signIn.start(ali, SignInChannel.PANEL, null);
        signIn.start(ali, SignInChannel.TABLET, null);
        assertThat(signIn.verify(panel.id(), SignInChannel.PANEL, sent.get(0)).userId()).isEqualTo(7L);
    }

    @Test
    void anotherCodeWaitsAMinuteAndReplacesTheFirst() {
        OtpChallenge waiting = signIn.start(ali, SignInChannel.PANEL, null);
        refused(Reason.TOO_SOON, () -> signIn.resend(waiting.id(), SignInChannel.PANEL, ali));

        now.addAndGet(OtpSignIn.RESEND_AFTER_MS);
        OtpChallenge renewed = signIn.resend(waiting.id(), SignInChannel.PANEL, ali);
        assertThat(renewed.id()).isEqualTo(waiting.id());
        assertThat(renewed.expiresAt()).isGreaterThan(waiting.expiresAt());
        if (!sent.get(0).equals(sent.get(1))) {
            refused(Reason.WRONG_CODE, () -> signIn.verify(waiting.id(), SignInChannel.PANEL, sent.get(0)));
        }
        assertThat(signIn.verify(waiting.id(), SignInChannel.PANEL, sent.get(1)).userId()).isEqualTo(7L);
    }

    @Test
    void aResendThatFailsLeavesTheFirstCodeWorking() {
        OtpChallenge waiting = signIn.start(ali, SignInChannel.PANEL, null);
        now.addAndGet(OtpSignIn.RESEND_AFTER_MS);
        when(sender.send(any(), anyString(), anyInt())).thenReturn("HTTP 500");
        refused(Reason.NOT_SENT, () -> signIn.resend(waiting.id(), SignInChannel.PANEL, ali));
        assertThat(signIn.verify(waiting.id(), SignInChannel.PANEL, sent.get(0)).userId()).isEqualTo(7L);
    }

    /** Issue R-62: only a refusal the class knows was undone, so the minute and the longer life stayed. */
    @Test
    void aResendThatFailsUnexpectedlyLeavesTheSignInAsItWas() {
        OtpChallenge waiting = signIn.start(ali, SignInChannel.PANEL, null);
        now.addAndGet(OtpSignIn.RESEND_AFTER_MS);
        when(sender.send(any(), anyString(), anyInt())).thenThrow(new IllegalStateException("boom"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> signIn.resend(waiting.id(), SignInChannel.PANEL, ali));
        assertThat(signIn.find(waiting.id(), SignInChannel.PANEL)).isEqualTo(waiting);

        doReturn(null).when(sender).send(any(), anyString(), anyInt());
        signIn.resend(waiting.id(), SignInChannel.PANEL, ali);
    }

    @Test
    void anAccountGetsABoundedNumberOfMessagesAnHourAndAnOutageDoesNotUseThemUp() {
        when(sender.send(any(), anyString(), anyInt())).thenReturn("HTTP 500");
        for (int i = 0; i < OtpSignIn.MAX_PER_HOUR * 2; i++) {
            refused(Reason.NOT_SENT, () -> signIn.start(ali, SignInChannel.PANEL, null));
        }
        when(sender.send(any(), anyString(), anyInt())).thenReturn(null);
        for (int i = 0; i < OtpSignIn.MAX_PER_HOUR; i++) {
            signIn.start(ali, SignInChannel.PANEL, null);
        }
        refused(Reason.LIMITED, () -> signIn.start(ali, SignInChannel.TABLET, null));
        signIn.start(user(8L), SignInChannel.PANEL, null);

        now.addAndGet(3_600_000L);
        signIn.start(ali, SignInChannel.PANEL, null);
    }

    @Test
    void aSenderThatFailsUnexpectedlyGivesTheMessageBack() {
        when(sender.send(any(), anyString(), anyInt())).thenThrow(new IllegalStateException("boom"));
        for (int i = 0; i < OtpSignIn.MAX_PER_HOUR; i++) {
            assertThatExceptionOfType(IllegalStateException.class)
                    .isThrownBy(() -> signIn.start(ali, SignInChannel.PANEL, null));
        }
        doReturn(null).when(sender).send(any(), anyString(), anyInt());
        signIn.start(ali, SignInChannel.PANEL, null);
    }

    @Test
    void theCodeIsAskedForOnlyWhereBothTheUserAndTheSettingSaySo() {
        when(settings.isAskedAt(SignInChannel.PANEL)).thenReturn(true);
        assertThat(signIn.isRequiredFor(ali, SignInChannel.PANEL)).isFalse();
        ali.setOtpEnabled(true);
        assertThat(signIn.isRequiredFor(ali, SignInChannel.PANEL)).isTrue();
        assertThat(signIn.isRequiredFor(ali, SignInChannel.TABLET)).isFalse();
    }

    /** A server set to Persian formats numbers in Persian digits; the code it compares with must not be. */
    @Test
    void theCodeIsInLatinDigitsWhateverTheServersLanguage() {
        java.util.Locale before = java.util.Locale.getDefault();
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("fa-IR-u-nu-arabext"));
        try {
            OtpChallenge waiting = signIn.start(ali, SignInChannel.PANEL, null);
            assertThat(sent.get(0)).matches("[0-9]{6}");
            assertThat(signIn.verify(waiting.id(), SignInChannel.PANEL, sent.get(0)).userId()).isEqualTo(7L);
        } finally {
            java.util.Locale.setDefault(before);
        }
    }
}
