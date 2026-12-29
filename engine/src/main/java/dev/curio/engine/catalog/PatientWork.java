package dev.curio.engine.catalog;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * Database work on whole tables, in one transaction. It may take minutes, unlike anything a request
 * waits for, so the usual limits of a few seconds are lifted for that one connection.
 */
@Component
class PatientWork {

    private static final int LIMIT_MILLIS = 300_000;

    interface Work<T> {
        T run(Connection connection) throws SQLException, IOException;
    }

    private final DataSource dataSource;

    PatientWork(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    <T> T run(Work<T> work) throws SQLException, IOException {
        try (Connection connection = dataSource.getConnection()) {
            int usual = connection.getNetworkTimeout();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                // Under the usual limits: if the database doesn't answer, find out quickly.
                statement.execute("SET LOCAL statement_timeout = 0");
                connection.setNetworkTimeout(Runnable::run, LIMIT_MILLIS);
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | IOException | RuntimeException problem) {
                connection.rollback();
                throw problem;
            } finally {
                connection.setNetworkTimeout(Runnable::run, usual);
            }
        }
    }
}
