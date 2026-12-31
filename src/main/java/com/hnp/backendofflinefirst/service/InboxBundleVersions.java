package com.hnp.backendofflinefirst.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.hnp.backendofflinefirst.dto.AssetCardDto;
import com.hnp.backendofflinefirst.dto.LogSheetBundleDto;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Lets the inbox leave out a round the tablet already holds exactly as it would be sent (issue R-68).
 *
 * <p>The version is a digest of the round's whole JSON, not of some {@code updated_at}: a round also
 * carries documents, asset history, alarms, reference lists and what this user may see, and none of
 * those move the round's own row. So nothing has to be remembered when a new part is added, and a
 * permission taken away changes the version like any other difference. The price is that the round is
 * still built for every pull; what is saved is the transfer.
 */
@Service
public class InboxBundleVersions {

    /** {@code <round id>:<version>}, comma separated. Sent only by an app that keeps the rounds it received. */
    public static final String HEADER = "X-Held-Bundles";

    private static final int MAX_HELD = 200;

    /**
     * The moment a card was read moves on every pull and is not a change. The tablet writes the
     * moment of the pull over the kept one: «unchanged» is a reading of the same card, now.
     */
    private interface WithoutReadingMoment {
        @JsonIgnore
        long asOf();
    }

    private final JsonMapper json;

    public InboxBundleVersions(JsonMapper json) {
        this.json = json.rebuild().addMixIn(AssetCardDto.class, WithoutReadingMoment.class).build();
    }

    /** What the tablet says it holds. Anything unreadable is left out, and that round is sent in full. */
    public static Map<Long, String> parse(String header) {
        Map<Long, String> held = new HashMap<>();
        if (header == null || header.isBlank()) {
            return held;
        }
        for (String part : header.split(",", MAX_HELD + 1)) {
            int colon = part.indexOf(':');
            if (colon <= 0 || held.size() >= MAX_HELD) {
                continue;
            }
            try {
                held.put(Long.parseLong(part.substring(0, colon).trim()), part.substring(colon + 1).trim());
            } catch (NumberFormatException ignored) {
                // Not an id: the round it meant is sent in full.
            }
        }
        return held;
    }

    /** The round with its version, or only its id and version when the tablet holds this very content. */
    public LogSheetBundleDto withoutWhatIsHeld(LogSheetBundleDto bundle, Map<Long, String> held) {
        Long id = bundle.getSheet().getId();
        String version = versionOf(bundle);
        if (version.equals(held.get(id))) {
            return LogSheetBundleDto.builder().unchangedId(id).version(version).build();
        }
        bundle.setVersion(version);
        return bundle;
    }

    private String versionOf(LogSheetBundleDto bundle) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            json.writeValue(new DigestOutputStream(OutputStream.nullOutputStream(), digest), bundle);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
