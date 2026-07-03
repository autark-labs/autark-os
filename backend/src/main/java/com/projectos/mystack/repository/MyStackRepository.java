package com.projectos.mystack.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import com.projectos.database.DatabaseBackedRepository;
import com.projectos.database.ProjectOsDatabase;
import com.projectos.marketplace.install.InstallationException;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.mystack.model.MyStackItem;
import com.projectos.mystack.model.ReplacementStatus;
import com.projectos.network.discovery.model.NetworkDevice;

@Repository
public class MyStackRepository extends DatabaseBackedRepository {

    @Autowired
    public MyStackRepository(ProjectOsDatabase database) {
        super(database);
    }

    public MyStackRepository(RuntimeLayout runtimeLayout) {
        this(new ProjectOsDatabase(runtimeLayout));
    }

    public MyStackItem upsertDeviceItem(NetworkDevice device, Instant now) {
        migrate();
        Optional<MyStackItem> existing = findByLinkedDeviceId(device.id());
        ReplacementLabels labels = replacementLabels(device);
        if (existing.isPresent()) {
            updateDeviceItem(existing.get().id(), device, labels, now);
            return findById(existing.get().id()).orElseThrow();
        }
        String id = "stack_" + UUID.randomUUID().toString().replace("-", "");
        insertDeviceItem(id, device, labels, now);
        return findById(id).orElseThrow();
    }

    public List<MyStackItem> findAll() {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from my_stack_items order by category, display_name, id")) {
            ResultSet resultSet = statement.executeQuery();
            List<MyStackItem> items = new ArrayList<>();
            while (resultSet.next()) {
                items.add(item(resultSet));
            }
            return items;
        } catch (SQLException exception) {
            throw new InstallationException("Unable to list My Stack items.", exception);
        }
    }

    public Optional<MyStackItem> findById(String id) {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from my_stack_items where id = ?")) {
            statement.setString(1, id);
            ResultSet resultSet = statement.executeQuery();
            return resultSet.next() ? Optional.of(item(resultSet)) : Optional.empty();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to read My Stack item.", exception);
        }
    }

    public Optional<MyStackItem> findByLinkedDeviceId(String deviceId) {
        migrate();
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement("select * from my_stack_items where linked_device_id = ?")) {
            statement.setString(1, deviceId);
            ResultSet resultSet = statement.executeQuery();
            return resultSet.next() ? Optional.of(item(resultSet)) : Optional.empty();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to read linked My Stack item.", exception);
        }
    }

    public void updateReplacementStatus(String itemId, ReplacementStatus status, Instant now) {
        migrate();
        String sql = "update my_stack_items set replacement_status = ?, updated_at = ? where id = ?";
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, status.name());
            statement.setString(2, now.toString());
            statement.setString(3, itemId);
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("My Stack item was not found.");
            }
        } catch (SQLException exception) {
            throw new InstallationException("Unable to update My Stack replacement status.", exception);
        }
    }

    private void insertDeviceItem(String id, NetworkDevice device, ReplacementLabels labels, Instant now) {
        String sql = """
                insert into my_stack_items(
                    id, stack_item_type, linked_device_id, display_name, category,
                    brand, device_type, last_seen_at, cloud_dependency_risk,
                    replacement_candidate, replacement_summary, replacement_status,
                    notes, created_at, updated_at
                )
                values(?, 'DEVICE', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            writeDeviceFields(statement, device, labels);
            statement.setString(11, ReplacementStatus.NOT_REVIEWED.name());
            statement.setString(12, clean(device.notes(), ""));
            statement.setString(13, now.toString());
            statement.setString(14, now.toString());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to create My Stack item.", exception);
        }
    }

    private void updateDeviceItem(String id, NetworkDevice device, ReplacementLabels labels, Instant now) {
        String sql = """
                update my_stack_items
                set display_name = ?,
                    category = ?,
                    brand = ?,
                    device_type = ?,
                    last_seen_at = ?,
                    cloud_dependency_risk = ?,
                    replacement_candidate = ?,
                    replacement_summary = ?,
                    notes = ?,
                    updated_at = ?
                where id = ?
                """;
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, clean(device.displayName(), "Network device"));
            statement.setString(2, category(device));
            statement.setString(3, cleanToNull(device.brand()));
            statement.setString(4, cleanToNull(device.deviceType()));
            statement.setString(5, device.lastSeenAt() == null ? null : device.lastSeenAt().toString());
            statement.setString(6, labels.cloudDependencyRisk());
            statement.setInt(7, labels.replacementCandidate() ? 1 : 0);
            statement.setString(8, labels.replacementSummary());
            statement.setString(9, clean(device.notes(), ""));
            statement.setString(10, now.toString());
            statement.setString(11, id);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new InstallationException("Unable to update My Stack item.", exception);
        }
    }

    private void writeDeviceFields(PreparedStatement statement, NetworkDevice device, ReplacementLabels labels) throws SQLException {
        statement.setString(2, device.id());
        statement.setString(3, clean(device.displayName(), "Network device"));
        statement.setString(4, category(device));
        statement.setString(5, cleanToNull(device.brand()));
        statement.setString(6, cleanToNull(device.deviceType()));
        statement.setString(7, device.lastSeenAt() == null ? null : device.lastSeenAt().toString());
        statement.setString(8, labels.cloudDependencyRisk());
        statement.setInt(9, labels.replacementCandidate() ? 1 : 0);
        statement.setString(10, labels.replacementSummary());
    }

    private MyStackItem item(ResultSet resultSet) throws SQLException {
        return new MyStackItem(
                resultSet.getString("id"),
                resultSet.getString("stack_item_type"),
                resultSet.getString("linked_device_id"),
                resultSet.getString("display_name"),
                resultSet.getString("category"),
                resultSet.getString("brand"),
                resultSet.getString("device_type"),
                instantOrNull(resultSet.getString("last_seen_at")),
                resultSet.getString("cloud_dependency_risk"),
                resultSet.getInt("replacement_candidate") == 1,
                resultSet.getString("replacement_summary"),
                resultSet.getString("replacement_status"),
                resultSet.getString("notes"),
                Instant.parse(resultSet.getString("created_at")),
                Instant.parse(resultSet.getString("updated_at")));
    }

    private String category(NetworkDevice device) {
        String type = normalized(device.deviceType());
        return switch (type) {
            case "CAMERA", "DOORBELL" -> "CAMERA";
            case "ROUTER", "ACCESS_POINT", "SWITCH", "NAS", "PRINTER" -> "NETWORK";
            case "SERVER", "PROJECT_OS_HOST", "PROJECT_OS_APP" -> "SERVER";
            case "TV", "SPEAKER", "MEDIA_DEVICE" -> "MEDIA";
            case "THERMOSTAT", "IOT_HUB", "SMART_HOME_DEVICE", "SMART_LIGHT" -> "SMART_HOME";
            default -> "UNKNOWN";
        };
    }

    public ReplacementLabels replacementLabels(NetworkDevice device) {
        String brand = normalized(device.brand());
        String type = normalized(device.deviceType());
        String name = normalized(device.displayName());
        if (brand.contains("RING") || name.contains("RING")) {
            return new ReplacementLabels(
                    "HIGH",
                    true,
                    "Potential cloud-dependent camera or doorbell. Track for a local-first camera path later.");
        }
        if ((brand.contains("GOOGLE") || brand.contains("NEST") || name.contains("NEST")) && "THERMOSTAT".equals(type)) {
            return new ReplacementLabels(
                    "MEDIUM",
                    true,
                    "Potential cloud-dependent thermostat. Review local-friendly thermostat options before replacing.");
        }
        return new ReplacementLabels("UNKNOWN", false, "");
    }

    private String normalized(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private String clean(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private String cleanToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Instant instantOrNull(String value) {
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    public record ReplacementLabels(
            String cloudDependencyRisk,
            boolean replacementCandidate,
            String replacementSummary) {
    }
}
