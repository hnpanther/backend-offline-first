package com.hnp.backendofflinefirst.service.outbound;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts what a target system's credential and secret headers hold (V71), so a database dump
 * alone does not hand out the plant's CMMS token.
 *
 * <p>AES-256-GCM with a key from the environment — {@code APP_OUTBOUND_SECRETS_KEY}, 32 bytes in
 * Base64 ({@code openssl rand -base64 32}) — never from the database or the repository. A value is
 * {@code v1:} + Base64(12-byte nonce ‖ ciphertext ‖ tag). Without a key nothing can be stored or
 * read: saving a secret is refused with a message, and a boot with secrets already stored is
 * refused by {@link OutboundSecretsStartupCheck} — there is no plaintext fallback.
 */
@Component
public class OutboundSecretCipher {

    private static final String PREFIX = "v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;
    private final String keyProblem;

    public OutboundSecretCipher(@Value("${app.outbound.secrets-key:}") String configuredKey) {
        SecretKeySpec parsed = null;
        String problem = null;
        if (configuredKey == null || configuredKey.isBlank()) {
            problem = "کلید رمزنگاری APP_OUTBOUND_SECRETS_KEY تنظیم نشده است؛ بدون آن هیچ رمز یا توکنی ذخیره نمی‌شود.";
        } else {
            try {
                byte[] bytes = Base64.getDecoder().decode(configuredKey.trim());
                if (bytes.length != 32) {
                    problem = "APP_OUTBOUND_SECRETS_KEY باید ۳۲ بایت در Base64 باشد (openssl rand -base64 32).";
                } else {
                    parsed = new SecretKeySpec(bytes, "AES");
                }
            } catch (IllegalArgumentException e) {
                problem = "APP_OUTBOUND_SECRETS_KEY باید ۳۲ بایت در Base64 باشد (openssl rand -base64 32).";
            }
        }
        this.key = parsed;
        this.keyProblem = problem;
    }

    public boolean isConfigured() {
        return key != null;
    }

    /** Why nothing can be encrypted, in the panel's language; null when a key is configured. */
    public String keyProblem() {
        return keyProblem;
    }

    public String encrypt(String plain) {
        requireKey();
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + sealed.length).put(nonce).put(sealed).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt an outbound secret", e);
        }
    }

    /** @throws IllegalStateException when there is no key, or the value was sealed under another one */
    public String decrypt(String stored) {
        requireKey();
        if (stored == null || !stored.startsWith(PREFIX)) {
            throw new IllegalStateException("رمز ذخیره‌شده خوانا نیست.");
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, NONCE_BYTES));
            return new String(cipher.doFinal(all, NONCE_BYTES, all.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Another key, or a tampered row. Never echo the value.
            throw new IllegalStateException("رمز ذخیره‌شده با کلید فعلی باز نمی‌شود؛ APP_OUTBOUND_SECRETS_KEY عوض شده است؟");
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new IllegalStateException(keyProblem);
        }
    }
}
