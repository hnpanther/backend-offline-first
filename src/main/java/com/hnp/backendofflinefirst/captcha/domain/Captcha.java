package com.hnp.backendofflinefirst.captcha.domain;

import com.hnp.backendofflinefirst.domain.SignInChannel;

/** A picture that was handed out and waits for its digits. */
public record Captcha(String id, SignInChannel channel, String answer, String address, long expiresAt) {
}
