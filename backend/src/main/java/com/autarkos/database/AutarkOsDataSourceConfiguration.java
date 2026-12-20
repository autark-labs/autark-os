package com.autarkos.database;

import java.io.IOException;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.sqlite.SQLiteDataSource;

import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.RuntimeLayout;

@Configuration
public class AutarkOsDataSourceConfiguration {

    static final int SQLITE_BUSY_TIMEOUT_MILLIS = 5_000;

    @Bean
    DataSource dataSource(RuntimeLayout runtimeLayout, AutarkOsDatabase database) {
        try {
            java.nio.file.Files.createDirectories(runtimeLayout.runtimeRoot());
            database.migrate();
        } catch (IOException exception) {
            throw new InstallationException("Unable to create Autark-OS runtime root.", exception);
        }
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + runtimeLayout.databasePath());
        // Xerial reserves the writer before the first statement of a writable transaction,
        // while Spring read-only transactions stay readers.
        dataSource.getConfig().setExplicitReadOnly(true);
        dataSource.setSynchronous("FULL");
        dataSource.setBusyTimeout(SQLITE_BUSY_TIMEOUT_MILLIS);
        return dataSource;
    }

    // SQLite takes an exclusive lock to checkpoint and remove the WAL on last close.
    // Keep that work off the request path. No transaction or read snapshot stays open.
    @Bean(destroyMethod = "close")
    AutoCloseable sqliteWalLifetime(DataSource dataSource) throws SQLException {
        var connection = dataSource.getConnection();
        try (var statement = connection.createStatement()) {
            statement.execute("pragma schema_version");
            return connection::close;
        } catch (SQLException failure) {
            connection.close();
            throw failure;
        }
    }
}
