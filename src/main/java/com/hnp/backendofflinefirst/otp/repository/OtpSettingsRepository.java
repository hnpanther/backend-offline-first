package com.hnp.backendofflinefirst.otp.repository;

import com.hnp.backendofflinefirst.otp.entity.OtpSettings;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OtpSettingsRepository extends JpaRepository<OtpSettings, Short> {

    /** The people whose sign-in changes when the setting is switched. */
    @Query("SELECT count(u) FROM User u WHERE u.otpEnabled = true AND u.active = true")
    long countActiveUsersWithCode();
}
