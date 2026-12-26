package com.hnp.backendofflinefirst.otp.service;

import com.hnp.backendofflinefirst.otp.domain.OtpMessage;
import com.hnp.backendofflinefirst.otp.entity.OtpSettings;
import com.hnp.backendofflinefirst.otp.repository.OtpSettingsRepository;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundCredentialPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** «ورود با کد یک‌بارمصرف»: where a sign-in code is posted, with what credential and in what text. */
@Service
@RequiredArgsConstructor
@Slf4j
public class OtpSettingsService {

    private static final String AUTHORIZATION = "Authorization";

    private final OtpSettingsRepository repository;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private final OutboundSecretCipher cipher;

    /** The form. A blank {@code headerValue} keeps the stored one; a blank {@code headerName} drops both. */
    public record Form(boolean enabled, String url, String headerName, String headerValue, String message) {
    }

    @Transactional(readOnly = true)
    public OtpSettings current() {
        return repository.findById(OtpSettings.ONLY_ID).orElseThrow();
    }

    @Transactional(readOnly = true)
    public boolean isEnabled() {
        return current().isEnabled();
    }

    /** How many active people the code applies to while it is switched on. */
    @Transactional(readOnly = true)
    public long usersWithCode() {
        return repository.countActiveUsersWithCode();
    }

    @Transactional
    public void save(Form form, Long actorUserId, long now) {
        OtpSettings settings = current();
        String url = trimToNull(form.url());
        String headerName = trimToNull(form.headerName());
        String headerValue = trimToNull(form.headerValue());
        String message = trimToNull(form.message());
        if (url != null) {
            targetPolicy.validate(url);
        }
        if (headerName != null && !AUTHORIZATION.equalsIgnoreCase(headerName)) {
            OutboundCredentialPolicy.validateHeaderName(headerName, "کلید احراز هویت");
        }
        if (headerName != null && headerValue != null) {
            OutboundCredentialPolicy.validateHeaderValue(headerValue, "مقدار هدر");
        }
        if (message != null) {
            message = message.replace("\r\n", "\n");
            OtpMessage.validate(message);
        }
        String sealed = headerName == null ? null : headerValue == null ? settings.getHeaderValueEnc() : encrypt(headerValue);
        if (form.enabled() && (url == null || headerName == null || sealed == null || message == null)) {
            throw new IllegalArgumentException("The address, both header fields and the message text are required to switch the code on.");
        }
        boolean switched = settings.isEnabled() != form.enabled();
        settings.setEnabled(form.enabled());
        settings.setUrl(url);
        settings.setHeaderName(headerName);
        settings.setHeaderValueEnc(sealed);
        settings.setMessage(message);
        settings.setUpdatedAt(now);
        settings.setUpdatedByUserId(actorUserId);
        repository.save(settings);
        if (switched) {
            log.warn("User {} switched the one-time sign-in code {}", actorUserId, form.enabled() ? "on" : "off");
        }
    }

    /** Without a key the cipher's own sentence is the answer: it names what the installation lacks. */
    private String encrypt(String value) {
        try {
            return cipher.encrypt(value);
        } catch (IllegalStateException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
