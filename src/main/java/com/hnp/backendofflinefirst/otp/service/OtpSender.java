package com.hnp.backendofflinefirst.otp.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hnp.backendofflinefirst.entity.User;
import com.hnp.backendofflinefirst.otp.domain.OtpMessage;
import com.hnp.backendofflinefirst.otp.entity.OtpSettings;
import com.hnp.backendofflinefirst.service.alarm.SignedWebhookPost;
import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Posts one message to the registered address. The body is a fixed contract:
 * {@code phone}, {@code content}, {@code email}, {@code personnelCode} and {@code type}, every key
 * always present. Any 2xx means the receiver took it.
 *
 * <p>Called with no transaction open, by the request that is signing in: the person waits for the
 * answer, so a failure is told at once. The code is in no log line and in no exception.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OtpSender {

    private static final String USER_AGENT = "mfdcs-sign-in/1";

    private final OtpSettingsService settings;
    private final OutboundSecretCipher cipher;
    private final SignedWebhookPost post;
    private final ObjectMapper objectMapper;

    @Value("${app.otp.type}")
    private String type = "otp";

    /** @return null when the receiver took it; else our own words for what went wrong, never the receiver's */
    public String send(User user, String otpCode, int minutes) {
        OtpSettings current = settings.current();
        if (current.getUrl() == null || current.getHeaderName() == null || current.getHeaderValueEnc() == null
                || current.getMessage() == null) {
            return "The settings are incomplete.";
        }
        String credential;
        try {
            credential = cipher.decrypt(current.getHeaderValueEnc());
        } catch (IllegalStateException e) {
            log.error("The one-time code's credential cannot be read; the encryption key changed or is missing");
            return e.getMessage();
        }
        String name = user.getFullName() == null || user.getFullName().isBlank() ? user.getUsername() : user.getFullName();
        SignedWebhookPost.Response response = post.send(SignedWebhookPost.Request.unsigned(current.getUrl(),
                UUID.randomUUID().toString(), "signin.code",
                body(user, OtpMessage.fill(current.getMessage(), name, otpCode, minutes)), USER_AGENT,
                List.of(Map.entry(current.getHeaderName(), credential))), 0);
        if (response.delivered()) {
            return null;
        }
        log.warn("A one-time code for user {} was not accepted: {}", user.getId(), response.error());
        return response.error();
    }

    private byte[] body(User user, String content) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", user.getPhoneNumber());
        body.put("content", content);
        body.put("email", user.getEmail());
        body.put("personnelCode", user.getPersonnelCode());
        body.put("type", type);
        try {
            return objectMapper.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            // Never the cause: its text may quote the message.
            throw new IllegalStateException("Could not write a one-time code message");
        }
    }
}
