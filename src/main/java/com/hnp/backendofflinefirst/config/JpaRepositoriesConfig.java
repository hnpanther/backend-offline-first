package com.hnp.backendofflinefirst.config;

import com.hnp.backendofflinefirst.repository.ChunkedIdRepository;
import com.hnp.backendofflinefirst.repository.LogSheetRepository;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/** Every repository is built on {@link ChunkedIdRepository}; otherwise Spring Boot's defaults. */
@Configuration
@EnableJpaRepositories(basePackageClasses = LogSheetRepository.class, repositoryBaseClass = ChunkedIdRepository.class)
public class JpaRepositoriesConfig {
}
