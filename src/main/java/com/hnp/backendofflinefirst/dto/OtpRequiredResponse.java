package com.hnp.backendofflinefirst.dto;

import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;

/**
 * {@code 202}: the password was right and a one-time code is awaited (V82). Durations rather than
 * times, because the tablet's clock may be wrong.
 *
 * @param code   always {@code OTP_REQUIRED}, so a client never mistakes this for a session
 * @param sentTo the masked phone number and e-mail address
 */
public record OtpRequiredResponse(String code, String challengeId, String sentTo, long validSeconds, long resendSeconds) {

    public static OtpRequiredResponse of(OtpChallenge challenge, long now) {
        return new OtpRequiredResponse("OTP_REQUIRED", challenge.id(), challenge.sentTo(),
                Math.max(0, (challenge.expiresAt() - now) / 1000), Math.max(0, (challenge.resendAt() - now + 999) / 1000));
    }
}
