package com.hnp.backendofflinefirst.otp.service;

import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.domain.SignInScope;
import com.hnp.backendofflinefirst.otp.domain.OtpMessage;
import com.hnp.backendofflinefirst.otp.entity.OtpSettings;
import com.hnp.backendofflinefirst.otp.repository.OtpSettingsRepository;
import com.hnp.backendofflinefirst.service.alarm.AlarmWebhookTargetPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundCredentialPolicy;
import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** «ورود با کد یک‌بارمصرف»: where a sign-in code is posted, with what credential and in what text. */
@Service
@Slf4j
public class OtpSettingsService {

    private static final String AUTHORIZATION = "Authorization";

    private final OtpSettingsRepository repository;
    private final AlarmWebhookTargetPolicy targetPolicy;
    private final OutboundSecretCipher cipher;
    private final boolean allowed;

    public OtpSettingsService(OtpSettingsRepository repository, AlarmWebhookTargetPolicy targetPolicy,
                              OutboundSecretCipher cipher, @Value("${app.login.otp.enabled}") boolean allowed) {
        this.repository = repository;
        this.targetPolicy = targetPolicy;
        this.cipher = cipher;
        this.allowed = allowed;
    }

    /** The form. A blank {@code headerValue} keeps the stored one; a blank {@code headerName} drops both. */
    public record Form(SignInScope scope, String url, String headerName, String headerValue, String message) {
    }

    @Transactional(readOnly = true)
    public OtpSettings current() {
        return repository.findById(OtpSettings.ONLY_ID).orElseThrow();
    }

    /**
     * {@code app.login.otp.enabled}. Off, nobody is asked for a code whatever the panel says: the way back
     * in when messages stop arriving and every administrator has the tick.
     */
    public boolean isAllowed() {
        return allowed;
    }

    /** Whether the code is asked at any door. */
    @Transactional(readOnly = true)
    public boolean isEnabled() {
        return allowed && current().getScope() != SignInScope.NONE;
    }

    @Transactional(readOnly = true)
    public boolean isAskedAt(SignInChannel channel) {
        return allowed && current().getScope().covers(channel);
    }

    /** How many active people the code applies to while it is switched on. */
    @Transactional(readOnly = true)
    public long usersWithCode() {
        return repository.countActiveUsersWithCode();
    }

    @Transactional
    public void save(Form form, Long actorUserId, long now) {
        if (!allowed) {
            throw new IllegalArgumentException("The one-time code is not allowed by the server's configuration.");
        }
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
        if (form.scope() != SignInScope.NONE && (url == null || headerName == null || sealed == null || message == null)) {
            throw new IllegalArgumentException("The address, both header fields and the message text are required to switch the code on.");
        }
        SignInScope before = settings.getScope();
        settings.setScope(form.scope());
        settings.setUrl(url);
        settings.setHeaderName(headerName);
        settings.setHeaderValueEnc(sealed);
        settings.setMessage(message);
        settings.setUpdatedAt(now);
        settings.setUpdatedByUserId(actorUserId);
        repository.save(settings);
        if (before != form.scope()) {
            log.warn("User {} changed where the one-time sign-in code is asked from {} to {}", actorUserId, before, form.scope());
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
