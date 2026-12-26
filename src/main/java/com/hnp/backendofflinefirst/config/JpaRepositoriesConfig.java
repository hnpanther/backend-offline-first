package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.repository.ChunkedIdRepository;
import com.hnp.backendofflinefirst.printing.repository.PrintFormatRepository;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportRepository;
import com.hnp.backendofflinefirst.excuse.repository.LogSheetExcuseRepository;
import com.hnp.backendofflinefirst.otp.repository.OtpSettingsRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Every repository is built on {@link ChunkedIdRepository}; otherwise Spring Boot's defaults. A module
 * that keeps its repositories in its own package (printing and reporting — V78, excuses — V79, the sign-in code — V82) is named here.
 */
@Configuration
@EnableJpaRepositories(
        basePackageClasses = {LogSheetRepository.class, PrintFormatRepository.class, CustomReportRepository.class,
                LogSheetExcuseRepository.class, OtpSettingsRepository.class},
        repositoryBaseClass = ChunkedIdRepository.class)
public class JpaRepositoriesConfig {
}
