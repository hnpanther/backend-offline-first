package com.hnp.backendofflinefirst.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.PreparedStatement;
import java.sql.Statement;

/**
 * Shared PostgreSQL instance for all integration tests (single container per JVM).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class AbstractPostgresIntegrationTest {

    protected static final PostgreSQLContainer<?> POSTGRES;

    static {
        POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("offline_first_test")
                .withUsername("test")
                .withPassword("test");
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void registerDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /** Deletes field records a test committed, saying that it is meant, as V86 asks. */
    public static void purge(JdbcTemplate jdbc, String sql, Object... args) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (Statement setting = connection.createStatement();
                 PreparedStatement delete = connection.prepareStatement(sql)) {
                setting.execute("SET app.record_purge = 'on'");
                try {
                    for (int i = 0; i < args.length; i++) {
                        delete.setObject(i + 1, args[i]);
                    }
                    delete.executeUpdate();
                } finally {
                    setting.execute("RESET app.record_purge");
                }
            }
            return null;
        });
    }
}
