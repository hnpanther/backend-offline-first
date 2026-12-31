package com.hnp.backendofflinefirst.captcha.service;

import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.domain.SignInScope;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Whether the picture is asked: {@code app.login.captcha.enabled} allows it, and the panel says where.
 * The property is also the way back in: with it off nothing is asked, whatever the panel says.
 */
@Service
@Slf4j
public class CaptchaSettings {

    private final AppSettingsService settings;
    private final boolean allowed;

    public CaptchaSettings(AppSettingsService settings, @Value("${app.login.captcha.enabled}") boolean allowed) {
        this.settings = settings;
        this.allowed = allowed;
    }

    public boolean isAllowed() {
        return allowed;
    }

    public SignInScope scope() {
        return settings.getLoginCaptchaScope();
    }

    public boolean isAskedAt(SignInChannel channel) {
        return allowed && scope().covers(channel);
    }

    public void save(SignInScope scope, Long actorUserId) {
        if (!allowed) {
            throw new IllegalArgumentException("The captcha is not allowed by the server's configuration.");
        }
        SignInScope before = scope();
        settings.saveLoginCaptchaScope(scope);
        if (before != scope) {
            log.warn("User {} changed where the sign-in captcha is asked from {} to {}", actorUserId, before, scope);
        }
    }
}
