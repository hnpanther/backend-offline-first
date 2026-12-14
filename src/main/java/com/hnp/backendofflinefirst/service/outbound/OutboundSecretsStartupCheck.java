package com.hnp.backendofflinefirst.service.outbound;

import com.hnp.backendofflinefirst.repository.OutboundTargetHeaderRepository;
import com.hnp.backendofflinefirst.repository.OutboundTargetRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when a target system's secret is stored and {@code APP_OUTBOUND_SECRETS_KEY}
 * is missing or malformed (V71). Starting anyway would leave every request to that system failing
 * an hour later with an error nobody reads; a refused boot says what is wrong at once.
 */
@Component
@RequiredArgsConstructor
public class OutboundSecretsStartupCheck implements ApplicationRunner {

    private final OutboundSecretCipher cipher;
    private final OutboundTargetRepository targetRepository;
    private final OutboundTargetHeaderRepository headerRepository;

    @Override
    public void run(ApplicationArguments args) {
        verify();
    }

    void verify() {
        if (cipher.isConfigured()) {
            return;
        }
        if (targetRepository.anyEncryptedCredential() || headerRepository.anySecret()) {
            throw new IllegalStateException("Outbound target secrets are stored but APP_OUTBOUND_SECRETS_KEY "
                    + "is missing or not 32 bytes of Base64. Set the key the secrets were saved with.");
        }
    }
}
