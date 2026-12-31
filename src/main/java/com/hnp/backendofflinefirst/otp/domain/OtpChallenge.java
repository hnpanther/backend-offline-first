package com.hnp.backendofflinefirst.otp.domain;

import com.hnp.backendofflinefirst.domain.SignInChannel;

/**
 * A sign-in whose password was right and whose code is awaited. The code itself is not in it.
 *
 * @param id       random; names the sign-in to the page or tablet that started it
 * @param deviceId the enrolled tablet that proved itself with the password, or null
 * @param sentTo   the masked phone and e-mail
 */
public record OtpChallenge(String id, SignInChannel channel, long userId, Long deviceId, String sentTo,
                           long expiresAt, long resendAt) {
}
