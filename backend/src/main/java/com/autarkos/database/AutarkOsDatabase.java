package com.autarkos.database;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.attribute.PosixFilePermission;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Set;

import org.flywaydb.core.Flyway;
import org.springframework.stereotype.Component;

import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.RuntimeLayout;

@Component
public class AutarkOsDatabase {

    private static final Set<PosixFilePermission> PRIVATE_DATABASE_PERMISSIONS =
            Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE);

    private final RuntimeLayout runtimeLayout;
    private volatile boolean migrated;

    public AutarkOsDatabase(RuntimeLayout runtimeLayout) {
        this.runtimeLayout = runtimeLayout;
    }

    public Connection connection() throws SQLException {
        migrate();
        return DriverManager.getConnection(jdbcUrl());
    }

    public synchronized void migrate() {
        if (migrated) {
            return;
        }
        try {
            java.nio.file.Files.createDirectories(runtimeLayout.runtimeRoot());
            checkUpgradeBoundary();
            Flyway.configure()
                    .dataSource(jdbcUrl(), null, null)
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .load()
                    .migrate();
            protectDatabaseFile();
            enableWriteAheadLogging();
            migrated = true;
        } catch (IOException | SQLException exception) {
            throw new InstallationException(
                    "Unable to prepare Autark-OS database storage.",
                    exception);
        } catch (InstallationException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new InstallationException("Unable to migrate Autark-OS database.", exception);
        }
    }

    // A direct start must not run V36–V38 over an older appliance, even if
    // its updater reported zero managed apps. Those migrations retire backup state.
    private void checkUpgradeBoundary() throws IOException, SQLException {
        String guidance = "Keep the previous release and export your data there. "
                + "Upgrades require the beta.39 SQLite app registry or newer.";
        var projects = runtimeLayout.runtimeRoot().resolve("projects");
        if (Files.isDirectory(projects)) {
            try (var entries = Files.list(projects)) {
                if (entries.anyMatch(path -> Files.isSymbolicLink(path)
                        || Files.exists(path.resolve("project.json"), LinkOption.NOFOLLOW_LINKS))) {
                    throw new InstallationException(guidance);
                }
            }
        }
        if (!Files.exists(runtimeLayout.databasePath())) {
            return;
        }
        try (var connection = DriverManager.getConnection(jdbcUrl());
                var statement = connection.createStatement()) {
            if (!statement.executeQuery("select 1 from sqlite_master where name='flyway_schema_history'").next()) {
                return;
            }
            var version = statement.executeQuery(
                    "select max(cast(version as integer)) from flyway_schema_history where success=1").getInt(1);
            if (version < 38 && (version >= 35 || Files.exists(runtimeLayout.identityPath())
                    || statement.executeQuery("select 1 from installed_apps limit 1").next()
                    || statement.executeQuery("select 1 from app_backups limit 1").next()
                    || statement.executeQuery("select 1 from project_settings where setting_key in "
                            + "('backupDestinationHistory','automaticBackupsEnabled','backupFrequency',"
                            + "'backupRetentionDays','backupTime') limit 1").next())) {
                throw new InstallationException(guidance);
            }
        }
    }

    private String jdbcUrl() {
        return "jdbc:sqlite:" + runtimeLayout.databasePath();
    }

    // Journal mode persists in the database. Switch once at startup, before serving requests.
    private void enableWriteAheadLogging() throws SQLException {
        try (var connection = DriverManager.getConnection(jdbcUrl());
                var statement = connection.createStatement();
                var mode = statement.executeQuery("pragma journal_mode=WAL")) {
            if (!mode.next() || !"wal".equalsIgnoreCase(mode.getString(1))) {
                throw new SQLException("The runtime database could not enable write-ahead logging.");
            }
        }
    }

    private void protectDatabaseFile() throws IOException {
        if (Files.isSymbolicLink(runtimeLayout.databasePath())
                || !Files.isRegularFile(
                        runtimeLayout.databasePath(),
                        LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(
                    "Autark-OS database must be a regular local file.");
        }
        try {
            Files.setPosixFilePermissions(
                    runtimeLayout.databasePath(),
                    PRIVATE_DATABASE_PERMISSIONS);
        } catch (UnsupportedOperationException ignored) {
            // The production appliance is POSIX. Other development file systems
            // retain their platform ownership and ACL behavior.
        }
    }
}
