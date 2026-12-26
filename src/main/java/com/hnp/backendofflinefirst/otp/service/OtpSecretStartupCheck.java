package com.hnp.backendofflinefirst.otp.service;

import com.hnp.backendofflinefirst.service.outbound.OutboundSecretCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when the code is switched on and its credential cannot be read, as V71 does for a
 * target system: everybody with a code would otherwise find out one by one that they cannot sign in.
 */
@Component
@RequiredArgsConstructor
public class OtpSecretStartupCheck implements ApplicationRunner {

    private final OtpSettingsService settings;
    private final OutboundSecretCipher cipher;

    @Override
    public void run(ApplicationArguments args) {
        if (!cipher.isConfigured() && settings.isEnabled()) {
            throw new IllegalStateException("The one-time sign-in code is switched on but APP_OUTBOUND_SECRETS_KEY "
                    + cipher.keyProblemForLog() + ". Set the key its credential was saved with.");
        }
    }
}
