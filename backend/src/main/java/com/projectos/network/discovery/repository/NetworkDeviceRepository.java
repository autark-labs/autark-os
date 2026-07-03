package com.projectos.network.discovery.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import com.projectos.database.DatabaseBackedRepository;
import com.projectos.database.ProjectOsDatabase;
import com.projectos.marketplace.install.InstallationException;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.model.DeviceObservation;
import com.projectos.network.discovery.model.DeviceIdentityHint;
import com.projectos.network.discovery.model.NetworkDevice;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.dto.DeviceClaimRequest;
import com.projectos.network.discovery.dto.DeviceRenameRequest;

@Repository
public class NetworkDeviceRepository extends DatabaseBackedRepository {

    @Autowired
    public NetworkDeviceRepository(ProjectOsDatabase database) {
        super(database);
    }

    public NetworkDeviceRepository(RuntimeLayout runtimeLayout) {
        this(new ProjectOsDatabase(runtimeLayout));
    }

    public String upsertDevice(NetworkObservationFinding finding, String scanRunId) {
        migrate();
        Optional<NetworkDevice> existing = findMatch(finding);
        if (existing.isPresent()) {
            NetworkDevice device = existing.get();
            updateDevice(device, finding, scanRunId);
            return device.id();
        }
        String id = "netdev_" + UUID.randomUUID().toString().replace("-", "");
        insertDevice(id, finding, scanRunId);
        return id;
    }

    public void addObservations(String scanRunId, List<NetworkObservationFinding> findings) {
        migrate();
        String sql = """
                insert into device_observations(
                    id, device_id, scan_run_id, source, ip, mac_address, mac_vendor,
                    hostname, interface_name, state, port, protocol, service_name,
                    service_product, service_version, raw_evidence_json, observed_at,
                    confidence_contribution
                )
                values(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            for (NetworkObservationFinding finding : findings) {
                statement.setString(1, "obs_" + UUID.randomUUID().toString().replace("-", ""));
                statement.setString(2, finding.deviceId());
                statement.setString(3, scanRunId);
                statement.setString(4, finding.source());
                statement.setString(5, cleanToNull(finding.ip()));
                statement.setString(6, normalizedMac(finding.macAddress()));
                statement.setString(7, cleanToNull(finding.macVendor()));
                statement.setString(8, cleanToNull(finding.hostname()));
                statement.setString(9, cleanToNull(finding.interfaceName()));
                statement.setString(10, cleanToNull(finding.state()));
                if (finding.port() == null) {
                    statement.setNull(11, java.sql.Types.INTEGER);
                } else {
                    statement.setInt(11, finding.port());
                }
                statement.setString(12, cleanToNull(finding.protocol()));
                statement.setString(13, cleanToNull(finding.serviceName()));
                statement.setString(14, cleanToNull(finding.serviceProduct()));
                statement.setString(15, cleanToNull(finding.serviceVersion()));
                statement.setString(16, finding.rawEvidenceJson() == null || finding.rawEvidenceJson().isBlank() ? "{}" : finding.rawEvidenceJson());
                statement.setString(17, finding.observedAt().toString());
                statement.setDouble(18, finding.confidenceContribution());
                statement.addBatch();
            }
            statement.executeBatch();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to save network device observations.", exception);
        }
    }

    public List<NetworkDevice> findAll() {
        return findAll(false);
    }

    public List<NetworkDevice> findAllIncludingIgnored() {
        return findAll(true);
    }

    private List<NetworkDevice> findAll(boolean includeIgnored) {
        migrate();
        String ignoredClause = includeIgnored ? "" : " where ignored = 0";
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from network_devices" + ignoredClause + " order by last_seen_at desc, display_name")) {
            ResultSet resultSet = statement.executeQuery();
            List<NetworkDevice> devices = new ArrayList<>();
            while (resultSet.next()) {
                devices.add(device(resultSet));
            }
            return devices;
        } catch (SQLException exception) {
            throw new InstallationException("Unable to list network devices.", exception);
        }
    }

    public List<String> knownIpsInSubnet(String subnet) {
        return findAllIncludingIgnored().stream()
                .map(NetworkDevice::primaryIp)
                .filter(ip -> ip != null && !ip.isBlank())
                .filter(ip -> subnet == null || subnet.isBlank() || subnetContains(subnet, ip))
                .distinct()
                .toList();
    }

    public Optional<NetworkDevice> findById(String id) {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from network_devices where id = ?")) {
            statement.setString(1, id);
            ResultSet resultSet = statement.executeQuery();
            if (resultSet.next()) {
                return Optional.of(device(resultSet));
            }
            return Optional.empty();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to read network device.", exception);
        }
    }

    public List<DeviceObservation> observationsForDevice(String deviceId) {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from device_observations where device_id = ? order by observed_at desc")) {
            statement.setString(1, deviceId);
            ResultSet resultSet = statement.executeQuery();
            List<DeviceObservation> observations = new ArrayList<>();
            while (resultSet.next()) {
                observations.add(observation(resultSet));
            }
            return observations;
        } catch (SQLException exception) {
            throw new InstallationException("Unable to list network device observations.", exception);
        }
    }

    public void replaceIdentityHints(String deviceId, List<DeviceIdentityHint> hints) {
        migrate();
        try (Connection connection = connection()) {
            try (PreparedStatement delete = connection.prepareStatement("delete from device_identity_hints where device_id = ?")) {
                delete.setString(1, deviceId);
                delete.executeUpdate();
            }
            String sql = """
                    insert into device_identity_hints(
                        id, device_id, brand, device_type, model_hint,
                        confidence, reason, created_at
                    )
                    values(?, ?, ?, ?, ?, ?, ?, ?)
                    """;
            try (PreparedStatement insert = connection.prepareStatement(sql)) {
                for (DeviceIdentityHint hint : hints) {
                    insert.setString(1, hint.id() == null || hint.id().isBlank() ? "hint_" + UUID.randomUUID().toString().replace("-", "") : hint.id());
                    insert.setString(2, deviceId);
                    insert.setString(3, cleanToNull(hint.brand()));
                    insert.setString(4, hint.deviceType());
                    insert.setString(5, cleanToNull(hint.modelHint()));
                    insert.setDouble(6, hint.confidence());
                    insert.setString(7, hint.reason() == null || hint.reason().isBlank() ? "Classifier evidence was not available." : hint.reason());
                    insert.setString(8, hint.createdAt() == null ? Instant.now().toString() : hint.createdAt().toString());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        } catch (SQLException exception) {
            throw new InstallationException("Unable to save network device identity hints.", exception);
        }
    }

    public List<DeviceIdentityHint> identityHintsForDevice(String deviceId) {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from device_identity_hints where device_id = ? order by confidence desc, created_at desc")) {
            statement.setString(1, deviceId);
            ResultSet resultSet = statement.executeQuery();
            List<DeviceIdentityHint> hints = new ArrayList<>();
            while (resultSet.next()) {
                hints.add(identityHint(resultSet));
            }
            return hints;
        } catch (SQLException exception) {
            throw new InstallationException("Unable to list network device identity hints.", exception);
        }
    }

    public void claimDevice(String deviceId, DeviceClaimRequest request, Instant now) {
        migrate();
        String sql = """
                update network_devices
                set display_name = ?,
                    device_type = ?,
                    brand = ?,
                    notes = ?,
                    claimed = 1,
                    ignored = 0,
                    updated_at = ?
                where id = ?
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, clean(request.displayName(), "Network device"));
            statement.setString(2, clean(request.deviceType(), "UNKNOWN").toUpperCase(java.util.Locale.ROOT));
            statement.setString(3, cleanToNull(request.brand()));
            statement.setString(4, clean(request.notes(), ""));
            statement.setString(5, now.toString());
            statement.setString(6, deviceId);
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("Network device was not found.");
            }
        } catch (SQLException exception) {
            throw new InstallationException("Unable to claim network device.", exception);
        }
    }

    public void renameDevice(String deviceId, DeviceRenameRequest request, Instant now) {
        migrate();
        String sql = """
                update network_devices
                set display_name = ?,
                    notes = ?,
                    updated_at = ?
                where id = ?
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, clean(request.displayName(), "Network device"));
            statement.setString(2, clean(request.notes(), ""));
            statement.setString(3, now.toString());
            statement.setString(4, deviceId);
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("Network device was not found.");
            }
        } catch (SQLException exception) {
            throw new InstallationException("Unable to rename network device.", exception);
        }
    }

    public void setIgnored(String deviceId, boolean ignored, Instant now) {
        migrate();
        String sql = "update network_devices set ignored = ?, updated_at = ? where id = ?";
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, ignored ? 1 : 0);
            statement.setString(2, now.toString());
            statement.setString(3, deviceId);
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("Network device was not found.");
            }
        } catch (SQLException exception) {
            throw new InstallationException("Unable to update network device visibility.", exception);
        }
    }

    public void updateReplacementLabels(String deviceId, String risk, boolean candidate, String summary, String status, Instant now) {
        migrate();
        String sql = """
                update network_devices
                set cloud_dependency_risk = ?,
                    replacement_candidate = ?,
                    replacement_summary = ?,
                    replacement_status = ?,
                    updated_at = ?
                where id = ?
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, clean(risk, "UNKNOWN"));
            statement.setInt(2, candidate ? 1 : 0);
            statement.setString(3, clean(summary, ""));
            statement.setString(4, clean(status, "NOT_REVIEWED"));
            statement.setString(5, now.toString());
            statement.setString(6, deviceId);
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("Network device was not found.");
            }
        } catch (SQLException exception) {
            throw new InstallationException("Unable to update network device replacement labels.", exception);
        }
    }

    private Optional<NetworkDevice> findMatch(NetworkObservationFinding finding) {
        String macAddress = normalizedMac(finding.macAddress());
        if (macAddress != null) {
            return findByColumn("primary_mac_address", macAddress);
        }
        if (finding.ip() != null && !finding.ip().isBlank()) {
            return findUnclaimedByIp(finding.ip());
        }
        return Optional.empty();
    }

    private Optional<NetworkDevice> findUnclaimedByIp(String ip) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from network_devices where primary_ip = ? and claimed = 0 limit 1")) {
            statement.setString(1, ip);
            ResultSet resultSet = statement.executeQuery();
            if (resultSet.next()) {
                return Optional.of(device(resultSet));
            }
            return Optional.empty();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to match network device by IP.", exception);
        }
    }

    private Optional<NetworkDevice> findByColumn(String column, String value) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from network_devices where " + column + " = ? limit 1")) {
            statement.setString(1, value);
            ResultSet resultSet = statement.executeQuery();
            if (resultSet.next()) {
                return Optional.of(device(resultSet));
            }
            return Optional.empty();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to match network device.", exception);
        }
    }

    private void insertDevice(String id, NetworkObservationFinding finding, String scanRunId) {
        String sql = """
                insert into network_devices(
                    id, display_name, device_type, brand, model, primary_ip,
                    primary_mac_address, mac_vendor, hostname, first_seen_at,
                    last_seen_at, last_scan_run_id, confidence_score, claimed,
                    ignored, suspicious, notes
                )
                values(?, ?, 'UNKNOWN', null, null, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, '')
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            statement.setString(2, displayName(finding));
            statement.setString(3, cleanToNull(finding.ip()));
            statement.setString(4, normalizedMac(finding.macAddress()));
            statement.setString(5, cleanToNull(finding.macVendor()));
            statement.setString(6, cleanToNull(finding.hostname()));
            statement.setString(7, finding.observedAt().toString());
            statement.setString(8, finding.observedAt().toString());
            statement.setString(9, scanRunId);
            statement.setDouble(10, finding.confidenceContribution());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to create network device.", exception);
        }
    }

    private void updateDevice(NetworkDevice device, NetworkObservationFinding finding, String scanRunId) {
        String sql = """
                update network_devices
                set display_name = case when claimed = 1 then display_name else ? end,
                    primary_ip = ?,
                    primary_mac_address = coalesce(?, primary_mac_address),
                    mac_vendor = coalesce(?, mac_vendor),
                    hostname = coalesce(?, hostname),
                    last_seen_at = ?,
                    last_scan_run_id = ?,
                    confidence_score = max(confidence_score, ?)
                where id = ?
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, displayName(finding));
            statement.setString(2, cleanToNull(finding.ip()));
            statement.setString(3, normalizedMac(finding.macAddress()));
            statement.setString(4, cleanToNull(finding.macVendor()));
            statement.setString(5, cleanToNull(finding.hostname()));
            statement.setString(6, finding.observedAt().toString());
            statement.setString(7, scanRunId);
            statement.setDouble(8, finding.confidenceContribution());
            statement.setString(9, device.id());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to update network device.", exception);
        }
    }

    private String displayName(NetworkObservationFinding finding) {
        if (finding.hostname() != null && !finding.hostname().isBlank()) {
            return finding.hostname().trim();
        }
        if (finding.macVendor() != null && !finding.macVendor().isBlank()) {
            return finding.macVendor().trim() + " device";
        }
        return finding.ip() == null || finding.ip().isBlank() ? "Unknown network device" : finding.ip().trim();
    }

    private NetworkDevice device(ResultSet resultSet) throws SQLException {
        return new NetworkDevice(
                resultSet.getString("id"),
                resultSet.getString("display_name"),
                resultSet.getString("device_type"),
                resultSet.getString("brand"),
                resultSet.getString("model"),
                resultSet.getString("primary_ip"),
                resultSet.getString("primary_mac_address"),
                resultSet.getString("mac_vendor"),
                resultSet.getString("hostname"),
                Instant.parse(resultSet.getString("first_seen_at")),
                Instant.parse(resultSet.getString("last_seen_at")),
                resultSet.getString("last_scan_run_id"),
                resultSet.getDouble("confidence_score"),
                resultSet.getInt("claimed") == 1,
                resultSet.getInt("ignored") == 1,
                resultSet.getInt("suspicious") == 1,
                resultSet.getString("notes"),
                resultSet.getString("cloud_dependency_risk"),
                resultSet.getInt("replacement_candidate") == 1,
                resultSet.getString("replacement_summary"),
                resultSet.getString("replacement_status"),
                instantOrNull(resultSet.getString("updated_at")));
    }

    private DeviceObservation observation(ResultSet resultSet) throws SQLException {
        return new DeviceObservation(
                resultSet.getString("id"),
                resultSet.getString("device_id"),
                resultSet.getString("scan_run_id"),
                resultSet.getString("source"),
                resultSet.getString("ip"),
                resultSet.getString("mac_address"),
                resultSet.getString("mac_vendor"),
                resultSet.getString("hostname"),
                resultSet.getString("interface_name"),
                resultSet.getString("state"),
                intOrNull(resultSet, "port"),
                resultSet.getString("protocol"),
                resultSet.getString("service_name"),
                resultSet.getString("service_product"),
                resultSet.getString("service_version"),
                resultSet.getString("raw_evidence_json"),
                Instant.parse(resultSet.getString("observed_at")),
                resultSet.getDouble("confidence_contribution"));
    }

    private DeviceIdentityHint identityHint(ResultSet resultSet) throws SQLException {
        return new DeviceIdentityHint(
                resultSet.getString("id"),
                resultSet.getString("device_id"),
                resultSet.getString("brand"),
                resultSet.getString("device_type"),
                resultSet.getString("model_hint"),
                resultSet.getDouble("confidence"),
                resultSet.getString("reason"),
                Instant.parse(resultSet.getString("created_at")));
    }

    private Integer intOrNull(ResultSet resultSet, String column) throws SQLException {
        int value = resultSet.getInt(column);
        return resultSet.wasNull() ? null : value;
    }

    private String normalizedMac(String value) {
        return value == null || value.isBlank() ? null : value.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private String cleanToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String clean(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private Instant instantOrNull(String value) {
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    private boolean subnetContains(String subnet, String ip) {
        String[] parts = subnet.split("/");
        if (parts.length != 2) {
            return false;
        }
        try {
            int prefix = Integer.parseInt(parts[1]);
            int mask = prefix == 0 ? 0 : (int) (0xffffffffL << (32 - prefix));
            return (ipv4(parts[0]) & mask) == (ipv4(ip) & mask);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private int ipv4(String address) {
        String[] parts = address.split("\\.");
        if (parts.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 address.");
        }
        int value = 0;
        for (String part : parts) {
            value = (value << 8) | Integer.parseInt(part);
        }
        return value;
    }
}
