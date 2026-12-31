package com.hnp.backendofflinefirst.captcha.domain;

/** What the person at the door gets. The answer is not in it. */
public record IssuedCaptcha(String id, byte[] png, int validSeconds) {
}
