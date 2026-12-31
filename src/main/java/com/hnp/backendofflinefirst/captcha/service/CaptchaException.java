package com.hnp.backendofflinefirst.captcha.service;

import org.springframework.security.core.AuthenticationException;

/** A sign-in that stopped at the picture. The password was not looked at. */
public class CaptchaException extends AuthenticationException {

    public enum Reason {
        REQUIRED("Type the digits shown in the picture."),
        WRONG("The digits typed are not the ones in the picture. A new picture is shown."),
        /** Too old, already used, or dropped because too many were waiting. */
        ENDED("The picture has expired. Type the digits of the new one.");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    CaptchaException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
