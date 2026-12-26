package com.hnp.backendofflinefirst.otp.service;

import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;
import org.springframework.security.core.AuthenticationException;

/** A sign-in that did not finish at the one-time code. */
public class OtpSignInException extends AuthenticationException {

    public enum Reason {
        /** Not a failure: the password was right and the code is on its way. */
        CODE_REQUIRED("A one-time code is required."),
        WRONG_CODE("The one-time code is wrong."),
        /** Expired, used, replaced by a newer sign-in, or guessed at too often. */
        ENDED("This one-time code is no longer valid. Sign in again."),
        TOO_SOON("A new one-time code cannot be sent yet."),
        LIMITED("Too many one-time codes were sent to this account. Try again later."),
        NOT_SENT("The one-time code could not be sent. Try again later or contact the administrator.");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;
    private final transient OtpChallenge challenge;

    OtpSignInException(Reason reason) {
        this(reason, null);
    }

    private OtpSignInException(Reason reason, OtpChallenge challenge) {
        super(reason.message);
        this.reason = reason;
        this.challenge = challenge;
    }

    /** How the panel's password step says that it is not the last one. */
    public static OtpSignInException codeRequired(OtpChallenge challenge) {
        return new OtpSignInException(Reason.CODE_REQUIRED, challenge);
    }

    /** For a sign-in that can no longer finish for a reason the code does not know: the account was closed. */
    public static OtpSignInException ended() {
        return new OtpSignInException(Reason.ENDED);
    }

    public Reason reason() {
        return reason;
    }

    /** Present for {@link Reason#CODE_REQUIRED} only. */
    public OtpChallenge challenge() {
        return challenge;
    }
}
