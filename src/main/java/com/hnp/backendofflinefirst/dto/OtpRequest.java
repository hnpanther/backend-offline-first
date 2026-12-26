package com.hnp.backendofflinefirst.dto;

/**
 * The second step of a tablet's sign-in (V82), and the request for another code, which reads only
 * {@code challengeId}. The component is {@code otpCode} because the log masks that name.
 */
public record OtpRequest(String challengeId, String otpCode, String deviceLabel) {
}
