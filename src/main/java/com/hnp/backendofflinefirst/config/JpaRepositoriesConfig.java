package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.repository.ChunkedIdRepository;
import com.hnp.backendofflinefirst.printing.repository.PrintFormatRepository;
import com.hnp.backendofflinefirst.reporting.repository.CustomReportRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Every repository is built on {@link ChunkedIdRepository}; otherwise Spring Boot's defaults. A module
 * that keeps its repositories in its own package (printing, reporting — V78) is named here.
 */
@Configuration
@EnableJpaRepositories(
        basePackageClasses = {LogSheetRepository.class, PrintFormatRepository.class, CustomReportRepository.class},
        repositoryBaseClass = ChunkedIdRepository.class)
public class JpaRepositoriesConfig {
}
