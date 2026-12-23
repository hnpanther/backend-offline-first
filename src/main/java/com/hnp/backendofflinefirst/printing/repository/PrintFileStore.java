package com.hnp.backendofflinefirst.printing.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * The module's bytes: Word templates and the letterhead. Plain JDBC rather than entities, so no list
 * query, session cache or audit row can ever carry a file.
 */
@Repository
@RequiredArgsConstructor
public class PrintFileStore {

    /** The organisation's name and logo; every part may be missing. */
    public record Letterhead(String organisationName, byte[] logo, String logoType) {
        public boolean hasLogo() {
            return logo != null && logo.length > 0;
        }
    }

    private final JdbcTemplate jdbc;

    public void saveTemplate(Long versionId, byte[] content) {
        jdbc.update("INSERT INTO print_format_files (version_id, content) VALUES (?, ?)", versionId, content);
    }

    public Optional<byte[]> template(Long versionId) {
        List<byte[]> found = jdbc.query("SELECT content FROM print_format_files WHERE version_id = ?",
                (rs, n) -> rs.getBytes(1), versionId);
        return found.stream().findFirst();
    }

    public Letterhead letterhead() {
        return jdbc.query("SELECT organisation_name, logo, logo_type FROM print_letterhead WHERE id = 1",
                        (rs, n) -> new Letterhead(rs.getString(1), rs.getBytes(2), rs.getString(3)))
                .stream().findFirst().orElse(new Letterhead(null, null, null));
    }

    public void saveOrganisationName(String name, long now) {
        jdbc.update("UPDATE print_letterhead SET organisation_name = ?, updated_at = ? WHERE id = 1", name, now);
    }

    public void saveLogo(byte[] logo, String type, long now) {
        jdbc.update("UPDATE print_letterhead SET logo = ?, logo_type = ?, updated_at = ? WHERE id = 1", logo, type, now);
    }
}
