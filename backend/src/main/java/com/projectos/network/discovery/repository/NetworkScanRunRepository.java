package com.projectos.network.discovery.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import com.projectos.database.DatabaseBackedRepository;
import com.projectos.database.ProjectOsDatabase;
import com.projectos.marketplace.install.InstallationException;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.model.NetworkScanRun;

@Repository
public class NetworkScanRunRepository extends DatabaseBackedRepository {

    @Autowired
    public NetworkScanRunRepository(ProjectOsDatabase database) {
        super(database);
    }

    public NetworkScanRunRepository(RuntimeLayout runtimeLayout) {
        this(new ProjectOsDatabase(runtimeLayout));
    }

    public NetworkScanRun create(String id, Instant startedAt, String scanMode, String subnet, String interfaceName, String requestedBy) {
        migrate();
        String sql = """
                insert into network_scan_runs(
                    id, started_at, completed_at, status, scan_mode, subnet,
                    interface_name, requested_by, error_message, summary_json
                )
                values(?, ?, null, 'RUNNING', ?, ?, ?, ?, null, '{}')
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            statement.setString(2, startedAt.toString());
            statement.setString(3, scanMode);
            statement.setString(4, subnet);
            statement.setString(5, interfaceName);
            statement.setString(6, requestedBy);
            statement.executeUpdate();
            return findById(id).orElseThrow();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to create network scan run.", exception);
        }
    }

    public Optional<NetworkScanRun> findById(String id) {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from network_scan_runs where id = ?")) {
            statement.setString(1, id);
            ResultSet resultSet = statement.executeQuery();
            if (resultSet.next()) {
                return Optional.of(scanRun(resultSet));
            }
            return Optional.empty();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to read network scan run.", exception);
        }
    }

    public List<NetworkScanRun> findAll() {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from network_scan_runs order by started_at desc")) {
            ResultSet resultSet = statement.executeQuery();
            List<NetworkScanRun> runs = new ArrayList<>();
            while (resultSet.next()) {
                runs.add(scanRun(resultSet));
            }
            return runs;
        } catch (SQLException exception) {
            throw new InstallationException("Unable to list network scan runs.", exception);
        }
    }

    public void complete(String id, Instant completedAt, String summaryJson) {
        update(id, completedAt, "COMPLETED", null, summaryJson == null || summaryJson.isBlank() ? "{}" : summaryJson);
    }

    public void fail(String id, Instant completedAt, String errorMessage) {
        update(id, completedAt, "FAILED", cleanError(errorMessage), "{}");
    }

    private void update(String id, Instant completedAt, String status, String errorMessage, String summaryJson) {
        migrate();
        String sql = """
                update network_scan_runs
                set completed_at = ?, status = ?, error_message = ?, summary_json = ?
                where id = ?
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, completedAt.toString());
            statement.setString(2, status);
            statement.setString(3, errorMessage);
            statement.setString(4, summaryJson);
            statement.setString(5, id);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to update network scan run.", exception);
        }
    }

    private NetworkScanRun scanRun(ResultSet resultSet) throws SQLException {
        return new NetworkScanRun(
                resultSet.getString("id"),
                Instant.parse(resultSet.getString("started_at")),
                instant(resultSet.getString("completed_at")),
                resultSet.getString("status"),
                resultSet.getString("scan_mode"),
                resultSet.getString("subnet"),
                resultSet.getString("interface_name"),
                resultSet.getString("requested_by"),
                resultSet.getString("error_message"),
                resultSet.getString("summary_json"));
    }

    private Instant instant(String value) {
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    private String cleanError(String value) {
        if (value == null || value.isBlank()) {
            return "Scan failed.";
        }
        String cleaned = value.replaceAll("\\s+", " ").trim();
        return cleaned.length() > 500 ? cleaned.substring(0, 500) : cleaned;
    }
}
