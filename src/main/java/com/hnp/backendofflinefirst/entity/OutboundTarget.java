package com.hnp.backendofflinefirst.entity;

import com.hnp.backendofflinefirst.domain.OutboundAuthKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.ToString;

/**
 * A system this server sends requests to (V71) — a CMMS, a warehouse, a permit system — registered
 * in «ارتباط با سامانه‌های دیگر». Its own table, not an alarm webhook receiver: it receives the
 * requests of outbound actions and never alarm events.
 *
 * <p>The credential is stored encrypted ({@code OutboundSecretCipher}); the signing secret is
 * stored as written, because the server signs with it on every request — exactly V21's rule for
 * a receiver. Both are kept out of {@code toString} and masked in {@code audit_log}.
 */
@Entity
@Table(name = "outbound_targets")
@Data
public class OutboundTarget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    /** Absolute http(s), fixed query parameters included. Checked by the target policy at save and per attempt. */
    @ToString.Exclude
    @Column(name = "url", nullable = false, length = 2000)
    private String url;

    @ToString.Exclude
    @Column(name = "signing_secret", nullable = false, length = 100)
    private String signingSecret;

    @Enumerated(EnumType.STRING)
    @Column(name = "auth_kind", nullable = false, length = 20)
    private OutboundAuthKind authKind = OutboundAuthKind.NONE;

    /** {@code API_KEY_HEADER} only; null means {@code X-API-Key}. */
    @Column(name = "auth_header_name", length = 64)
    private String authHeaderName;

    /** {@code BASIC} only. Not a secret: it is shown on the page. */
    @Column(name = "auth_username", length = 200)
    private String authUsername;

    @ToString.Exclude
    @Column(name = "auth_secret_enc")
    private String authSecretEnc;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
