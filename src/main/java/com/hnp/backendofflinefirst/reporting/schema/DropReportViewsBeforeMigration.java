package com.hnp.backendofflinefirst.reporting.schema;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.sql.Statement;

/**
 * A view makes PostgreSQL refuse a change of any column it reads, so the schema «report» is emptied
 * just before a migration runs, on the migration's own connection. The application rebuilds it.
 *
 * <p>Registered even while reports are switched off: the views may be left from when they were on.
 */
@Component
public class DropReportViewsBeforeMigration implements Callback {

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_EACH_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        try (Statement statement = context.getConnection().createStatement()) {
            statement.execute(ReportSchemaService.DROP_ALL);
        } catch (SQLException e) {
            throw new IllegalStateException("The report views could not be dropped before the migration: " + e.getMessage(), e);
        }
    }

    @Override
    public String getCallbackName() {
        return "drop-report-views";
    }
}
