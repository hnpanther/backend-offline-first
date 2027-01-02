package com.hnp.backendofflinefirst.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service refuses in English and {@link ErrorTranslator} words it for the person who reads it.
 * Nothing connects the two, so a new refusal used to reach an operator's screen in English until
 * somebody happened to trigger it. This reads the refusals out of the source instead.
 *
 * <p>Only a message written as one literal is checked: the shape of a concatenated one is not
 * visible here.
 */
class EveryRefusalIsInPersianTest {

    private static final Path SOURCE = Path.of("src/main/java");

    private static final Pattern REFUSAL = Pattern.compile(
            "throw new (?:IllegalArgumentException|IllegalStateException|AccessDeniedException|"
                    + "AttachmentIdTakenException|TooManyLookupsException)\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\)");

    /** Never on a panel page or a tablet: start-up checks, storage and crypto internals, and the English integration API. */
    private static final Set<String> NOT_FOR_A_PERSON = Set.of(
            "AlarmWebhookEndpointService.java:Could not serialise the webhook test payload",
            "OtpSender.java:Could not write a one-time code message",
            "AlarmWebhookOutbox.java:Could not serialise the alarm webhook payload",
            "OutboundActionDefinition.java:Stored outbound action JSON is not valid",
            "OutboundSecretCipher.java:Could not encrypt an outbound secret",
            "JwtService.java:app.auth.jwt.secret must be at least 32 bytes.");

    private static final Set<String> INTERNAL_FILES = Set.of(
            "ApiKeyCredentials.java", "ApiKeyScopeService.java", "DeviceKeys.java", "SignatureValues.java",
            "SignedWebhookPost.java", "WebSessionService.java", "TrustAllLdapSslSocketFactory.java",
            "LdapTrustStoreSocketFactory.java", "FilesystemBlobStore.java", "S3BlobStore.java",
            "ReferenceDocumentStorage.java", "AttachmentStorageService.java",
            "IntegrationCursor.java", "IntegrationFormQuery.java", "IntegrationKeyScope.java", "IntegrationLogSheetQuery.java",
            "OutboundRequestStatusService.java", "MasterDataUniquenessValidator.java");

    @Test
    void everyRefusalAPersonCanMeetHasPersianWords() throws IOException {
        Set<String> english = new TreeSet<>();
        try (Stream<Path> files = Files.walk(SOURCE)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String name = file.getFileName().toString();
                if (INTERNAL_FILES.contains(name)) {
                    continue;
                }
                Matcher refusal = REFUSAL.matcher(Files.readString(file));
                while (refusal.find()) {
                    String message = refusal.group(1).replace("\\\"", "\"");
                    if (!NOT_FOR_A_PERSON.contains(name + ":" + message)
                            && !hasPersian(ErrorTranslator.toFa(message))) {
                        english.add(name + ":" + message);
                    }
                }
            }
        }
        assertThat(english).as("refusals shown in English — word them in ErrorTranslator").isEmpty();
    }

    private static boolean hasPersian(String text) {
        return text != null && text.chars().anyMatch(c -> c >= 0x0600 && c <= 0x06FF);
    }
}
