package com.hnp.backendofflinefirst.reporting;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** {@code app.sql-reports.*}. */
@Component
@ConfigurationProperties(prefix = "app.sql-reports")
@Getter
@Setter
public class ReportingProperties {
    private boolean enabled;
    private Datasource datasource = new Datasource();
    private int concurrentRuns = 2;
    private int timeoutSeconds = 15;
    private int exportTimeoutSeconds = 60;
    private int screenRows = 1000;
    private long viewCheckMs = 300_000;
    private int runLogDays = 180;

    /** The second connection: a role that can read the views of the schema «report» and nothing else. */
    @Getter
    @Setter
    public static class Datasource {
        private String url;
        private String username = "offline_first_report";
        private String password;
    }
}
