package com.autarkos.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Locale;
import java.util.Set;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.flywaydb.core.Flyway;

import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.testsupport.JpaTestRepositories;

class AutarkOsDatabaseTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void migratesRuntimeDatabaseWithFlywayAndExposesConnections() throws Exception {
        RuntimeLayout runtimeLayout = runtimeLayout();
        AutarkOsDatabase database = new AutarkOsDatabase(runtimeLayout);

        database.migrate();

        assertThat(Files.exists(runtimeLayout.databasePath())).isTrue();
        try (Connection connection = database.connection(); Statement statement = connection.createStatement()) {
            assertThat(tableExists(statement, "flyway_schema_history")).isTrue();
            assertThat(tableExists(statement, "activity_logs")).isTrue();
            assertThat(tableExists(statement, "installed_apps")).isTrue();
            assertThat(tableExists(statement, "project_settings")).isTrue();
            assertThat(columnExists(statement, "installed_app_settings", "private_access_url")).isTrue();
            assertThat(columnExists(statement, "installed_app_settings", "auto_repair_enabled")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "app_instance_id")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "catalog_app_id")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "autark_os_instance_id")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "runtime_path_or_hash")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "install_state")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "ownership_status")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "created_at")).isTrue();
            assertThat(columnExists(statement, "installed_apps", "updated_at")).isTrue();
            assertThat(columnExists(statement, "app_health", "startup_grace")).isTrue();
            assertThat(tableExists(statement, "app_backups")).isFalse();
            assertThat(tableExists(statement, "pro_entitlement_cache")).isTrue();
            assertThat(tableExists(statement, "pro_release_state")).isTrue();
            assertThat(tableExists(statement, "pro_release_history")).isTrue();
            assertThat(tableExists(statement, "extension_state")).isTrue();
            assertThat(columnExists(
                    statement,
                    "extension_state",
                    "opaque_state")).isTrue();
            assertThat(tableExists(
                    statement,
                    "pro_guardian_analysis_runs")).isFalse();
            assertThat(tableExists(
                    statement,
                    "pro_guardian_findings")).isFalse();
        }
        if (Files.getFileStore(runtimeLayout.databasePath())
                .supportsFileAttributeView("posix")) {
            assertThat(Files.getPosixFilePermissions(runtimeLayout.databasePath()))
                    .isEqualTo(Set.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE));
        }
    }

    @Test
    void closingAnIndividualRequestDoesNotTearDownTheRunningServicesWal() throws Exception {
        var layout = runtimeLayout();
        var apps = JpaTestRepositories.installedAppRepository(layout);
        var wal = Path.of(layout.databasePath() + "-wal");
        try (var writer = java.sql.DriverManager.getConnection("jdbc:sqlite:" + layout.databasePath());
                var statement = writer.createStatement()) {
            statement.execute("create table request_probe (value integer)");
        }
        assertThat(wal).isNotEmptyFile();
        assertThat(apps.findAllApps()).isEmpty();
        assertThat(wal).isNotEmptyFile();
    }

    @Test
    void inventoryAndSchedulerReadCommittedStateWhileWriterHoldsDatabase() throws Exception {
        var layout = runtimeLayout();
        var apps = JpaTestRepositories.installedAppRepository(layout);
        var jobs = JpaTestRepositories.jobRepository(layout);
        try (var writer = java.sql.DriverManager.getConnection("jdbc:sqlite:" + layout.databasePath());
                var statement = writer.createStatement()) {
            // Hold the exclusive phase beyond the reader timeout, without racing two threads.
            statement.execute("begin exclusive");
            try {
                assertThat(apps.findAllApps()).isEmpty();
                assertThat(apps.ownershipFor("missing")).isEmpty();
            } finally {
                statement.execute("rollback");
            }
        }
    }

    @Test
    void readersSeeOnlyCommittedChangesAndDurabilitySurvivesReopening() throws Exception {
        var layout = runtimeLayout();
        var database = new AutarkOsDatabase(layout);
        var source = new AutarkOsDataSourceConfiguration().dataSource(layout, database);
        try (var writer = source.getConnection(); var writes = writer.createStatement();
                var reader = source.getConnection(); var reads = reader.createStatement()) {
            assertThat(reads.executeQuery("pragma journal_mode").getString(1)).isEqualTo("wal");
            assertThat(reads.executeQuery("pragma synchronous").getInt(1)).isEqualTo(2);
            writes.execute("create table probe (value integer)");
            writes.execute("insert into probe values (1)");
            writes.execute("begin exclusive");
            writes.execute("update probe set value = 2");
            assertThat(reads.executeQuery("select value from probe").getInt(1)).isOne();
            writes.execute("commit");
            assertThat(reads.executeQuery("select value from probe").getInt(1)).isEqualTo(2);
            writes.execute("begin immediate");
            writes.execute("update probe set value = 3");
            writes.execute("rollback");
        }
        try (var connection = new AutarkOsDatabase(layout).connection(); var reads = connection.createStatement()) {
            assertThat(reads.executeQuery("pragma journal_mode").getString(1)).isEqualTo("wal");
            assertThat(reads.executeQuery("select value from probe").getInt(1)).isEqualTo(2);
            assertThat(reads.executeQuery("pragma integrity_check").getString(1)).isEqualTo("ok");
        }
    }

    @Test
    void readThenWriteTransactionsWaitBeforeReadingInsteadOfFailingOnUpgrade() throws Exception {
        RuntimeLayout layout = runtimeLayout();
        DataSource source = new AutarkOsDataSourceConfiguration().dataSource(layout, new AutarkOsDatabase(layout));
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
             var first = source.getConnection()) {
            first.setAutoCommit(false);
            try (var statement = first.createStatement(); var rows = statement.executeQuery("select count(*) from installed_apps")) {
                assertThat(rows.next()).isTrue();
            }
            var attempted = new java.util.concurrent.CountDownLatch(1);
            var read = new java.util.concurrent.CountDownLatch(1);
            var second = executor.submit(() -> {
                try (var connection = source.getConnection()) {
                    attempted.countDown();
                    connection.setAutoCommit(false);
                    try (var statement = connection.createStatement()) {
                        try (var rows = statement.executeQuery("select count(*) from installed_apps")) { rows.next(); }
                        read.countDown();
                        statement.executeUpdate("update installed_apps set status = 'Ready'");
                    }
                    connection.commit();
                }
                return true;
            });
            try {
                assertThat(attempted.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThat(read.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)).isFalse();
                try (var statement = first.createStatement()) { statement.executeUpdate("update installed_apps set status = 'Paused'"); }
                // End the unit of work. Xerial commit() alone immediately
                // begins the next transaction while auto-commit is disabled.
                first.setAutoCommit(true);
                assertThat(second.get(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            } finally {
                if (!first.getAutoCommit()) {
                    first.rollback();
                    first.setAutoCommit(true);
                }
            }
        }
    }

    @Test
    void configuredDataSourceBoundsConcurrentWriterWaits() throws Exception {
        RuntimeLayout runtimeLayout = runtimeLayout();
        AutarkOsDatabase database = new AutarkOsDatabase(runtimeLayout);
        DataSource dataSource = new AutarkOsDataSourceConfiguration()
                .dataSource(runtimeLayout, database);

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet result =
                        statement.executeQuery("pragma busy_timeout")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1))
                    .isEqualTo(
                            AutarkOsDataSourceConfiguration
                                    .SQLITE_BUSY_TIMEOUT_MILLIS);
        }
    }

    @Test
    void autarkOsDatabaseDoesNotRepairSchemaOutsideFlyway() throws Exception {
        Path source = Path.of("src/main/java/com/autarkos/database/AutarkOsDatabase.java");
        String databaseSource = Files.readString(source).toLowerCase(Locale.ROOT);

        assertThat(databaseSource)
                .doesNotContain("ensurecolumn")
                .doesNotContain("alter table");
    }

    @Test
    void rejectsUnboundedOrUnredactedProRefreshMetadata() throws Exception {
        RuntimeLayout runtimeLayout = runtimeLayout();
        AutarkOsDatabase database = new AutarkOsDatabase(runtimeLayout);
        database.migrate();

        try (Connection connection = database.connection();
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    insert into pro_entitlement_cache(
                        cache_id,
                        schema_version,
                        consecutive_failures,
                        created_at,
                        updated_at
                    ) values (
                        1,
                        '1',
                        0,
                        '2026-07-19T12:00:00Z',
                        '2026-07-19T12:00:00Z'
                    )
                    """);

            assertThatThrownBy(() -> statement.executeUpdate("""
                    update pro_entitlement_cache
                    set last_failure_category = 'remote-message',
                        consecutive_failures = 31
                    where cache_id = 1
                    """))
                    .isInstanceOf(java.sql.SQLException.class)
                    .hasMessageContaining(
                            "invalid Pro entitlement refresh metadata");
        }
    }

    @Test
    void removesPersistedProTablesWhenUpgradingToTheFreeRelease() throws Exception {
        RuntimeLayout runtimeLayout = runtimeLayout();
        String jdbcUrl = "jdbc:sqlite:" + runtimeLayout.databasePath();

        Flyway.configure()
                .dataSource(jdbcUrl, null, null)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target("14")
                .load()
                .migrate();

        try (Connection connection = java.sql.DriverManager.getConnection(jdbcUrl); Statement statement = connection.createStatement()) {
            assertThat(tableExists(statement, "pro_settings")).isTrue();
            assertThat(tableExists(statement, "pro_feed_cache")).isTrue();
            assertThat(tableExists(statement, "pro_notifications")).isTrue();
            assertThat(tableExists(statement, "pro_mobile_pairing")).isTrue();
        }

        new AutarkOsDatabase(runtimeLayout).migrate();

        try (Connection connection = java.sql.DriverManager.getConnection(jdbcUrl); Statement statement = connection.createStatement()) {
            assertThat(tableExists(statement, "pro_settings")).isFalse();
            assertThat(tableExists(statement, "pro_feed_cache")).isFalse();
            assertThat(tableExists(statement, "pro_notifications")).isFalse();
            assertThat(tableExists(statement, "pro_mobile_pairing")).isFalse();
        }
    }

    @Test
    void preservesHistoricalPinnedLinksWhenUpgradingTheOwnershipSchema() throws Exception {
        RuntimeLayout runtimeLayout = runtimeLayout();
        String jdbcUrl = "jdbc:sqlite:" + runtimeLayout.databasePath();

        Flyway.configure()
                .dataSource(jdbcUrl, null, null)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target("9")
                .load()
                .migrate();

        try (Connection connection = java.sql.DriverManager.getConnection(jdbcUrl); Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    insert into observed_services(
                        id, source, fingerprint, display_name, url, category, access_scope,
                        catalog_app_id, catalog_match_confidence, ownership_state, user_visibility,
                        runtime_state, health_check_enabled, first_seen_at, last_seen_at, pinned_at,
                        metadata_json
                    ) values (
                        'manual:legacy-link', 'manual_url', 'https://legacy.example', 'Legacy link',
                        'https://legacy.example', 'External', 'LAN', null, 'unknown', 'external',
                        'pinned', 'unknown', false, '2026-01-01T00:00:00Z',
                        '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z', '{}'
                    )
                    """);
        }

        new AutarkOsDatabase(runtimeLayout).migrate();

        try (Connection connection = java.sql.DriverManager.getConnection(jdbcUrl);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("select user_visibility, pinned_at from observed_services where id = 'manual:legacy-link'")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString("user_visibility")).isEqualTo("pinned");
            assertThat(result.getString("pinned_at")).isEqualTo("2026-01-01T00:00:00Z");
        }
    }

    @Test
    void rejectsAnOlderApplianceBeforeRetiringItsBackups() throws Exception {
        RuntimeLayout layout = runtimeLayout();
        String url = "jdbc:sqlite:" + layout.databasePath();
        Flyway.configure().dataSource(url, null, null).target("35").load().migrate();
        try (var connection = java.sql.DriverManager.getConnection(url); var statement = connection.createStatement()) {
            statement.executeUpdate("insert into project_settings(setting_key,setting_value,updated_at) values ('backupTime','03:00','2026-01-01')");
        }
        assertThatThrownBy(() -> new AutarkOsDatabase(layout).migrate()).hasMessageContaining("beta.39");
        try (var connection = java.sql.DriverManager.getConnection(url); var statement = connection.createStatement()) {
            assertThat(tableExists(statement, "app_backups")).isTrue();
            assertThat(statement.executeQuery("select setting_value from project_settings where setting_key='backupTime'")
                    .getString(1)).isEqualTo("03:00");
        }
    }

    @Test
    void legacyProjectCannotDisappearEvenWhenNoContainerOrRegistrationRemains() throws Exception {
        RuntimeLayout layout = runtimeLayout();
        new AutarkOsDatabase(layout).migrate();
        Path project = Files.createDirectories(layout.runtimeRoot().resolve("projects/project-old")).resolve("project.json");
        Files.writeString(project, "old registration");
        assertThatThrownBy(() -> new AutarkOsDatabase(layout).migrate()).hasMessageContaining("previous release");
        assertThat(Files.readString(project)).isEqualTo("old registration");
    }

    private boolean tableExists(Statement statement, String tableName) throws Exception {
        try (ResultSet resultSet = statement.executeQuery("select name from sqlite_master where type = 'table' and name = '" + tableName + "'")) {
            return resultSet.next();
        }
    }

    private boolean columnExists(Statement statement, String tableName, String columnName) throws Exception {
        try (ResultSet resultSet = statement.executeQuery("pragma table_info(" + tableName + ")")) {
            while (resultSet.next()) {
                if (columnName.equals(resultSet.getString("name"))) {
                    return true;
                }
            }
            return false;
        }
    }

    private RuntimeLayout runtimeLayout() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
