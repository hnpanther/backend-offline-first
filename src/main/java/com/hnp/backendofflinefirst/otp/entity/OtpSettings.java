package com.hnp.backendofflinefirst.otp.entity;

import jakarta.persistence.Column;
import com.hnp.backendofflinefirst.domain.SignInScope;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.ToString;

/** The one row of the sign-in code's settings (V82); the migration writes it, switched off. */
@Entity
@Table(name = "otp_settings")
@Data
public class OtpSettings {

    public static final Short ONLY_ID = 1;

    @Id
    @Column(name = "id")
    private Short id = ONLY_ID;

    /** At which doors the code is asked (V86). */
    @Enumerated(EnumType.STRING)
    @Column(name = "scope", nullable = false, length = 10)
    private SignInScope scope = SignInScope.NONE;

    /** Absolute http(s). Checked by the webhook target policy at save and before every message. */
    @Column(name = "url", length = 2000)
    private String url;

    @Column(name = "header_name", length = 64)
    private String headerName;

    @ToString.Exclude
    @Column(name = "header_value_enc")
    private String headerValueEnc;

    @Column(name = "message", length = 500)
    private String message;

    @Column(name = "updated_at")
    private Long updatedAt;

    @Column(name = "updated_by_user_id")
    private Long updatedByUserId;
}
