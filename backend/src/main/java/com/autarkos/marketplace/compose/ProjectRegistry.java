package com.autarkos.marketplace.compose;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.autarkos.marketplace.compose.ComposeProjects.Registration;
import static com.autarkos.marketplace.compose.ComposePlan.require;

/** The same installed_apps identity is used for deploys, health, launchers, jobs and recovery. */
@Repository
class ProjectRegistry {
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;

    ProjectRegistry(DataSource source) {
        this(source, new DataSourceTransactionManager(source));
    }

    @Autowired
    ProjectRegistry(DataSource source, PlatformTransactionManager transactions) {
        db = new JdbcTemplate(source);
        transaction = new TransactionTemplate(transactions);
    }

    // A local, installation-scoped token is the only authority to discard an unfinished set.
    String pendingRestore(String key) {
        var tokens = db.queryForList("select setting_value from project_settings where setting_key=?", String.class, key);
        return tokens.isEmpty() ? null : UUID.fromString(tokens.getFirst()).toString();
    }

    void beginRestore(String key, String token) {
        db.update("insert into project_settings(setting_key,setting_value,updated_at) values(?,?,?)",
                key, token, Instant.now().toString());
    }

    void finishRestore(String key, String token, Runnable publish) {
        transaction.executeWithoutResult(tx -> {
            require(ids().isEmpty() && db.update("delete from project_settings where setting_key=? and setting_value=?",
                    key, token) == 1, "The installation changed. Review My Apps before retrying.");
            publish.run();
        });
    }

    Set<String> ids() {
        return new LinkedHashSet<>(db.queryForList(
                "select app_id from installed_apps order by app_name collate nocase, app_id", String.class));
    }

    boolean hasTemplate(String template) {
        return Boolean.TRUE.equals(db.queryForObject(
                "select exists(select 1 from installed_apps where catalog_app_id=?)", Boolean.class, template));
    }

    Set<Integer> reservedPorts() {
        return new HashSet<>(db.queryForList("""
                select s.expected_local_port from installed_app_settings s
                join installed_apps a on a.app_id=s.app_id where s.expected_local_port is not null
                """, Integer.class));
    }

    Registration read(String id, String instance, Path directory, String project) {
        var rows = db.query("""
                select a.*, s.access_url as local_url, s.private_access_url, s.desired_access_mode,
                       s.expected_local_port from installed_apps a
                join installed_app_settings s on a.app_id=s.app_id
                where a.app_id=? and a.app_instance_id=? and a.autark_os_instance_id=?
                  and a.ownership_status='owned' and a.runtime_path=? and a.compose_project=?
                  and a.runtime_path_or_hash=a.runtime_path and a.compose_source is not null
                  and a.revision is not null and a.compose_checksum is not null
                """, (rs, row) -> {
            String local = rs.getString("local_url");
            String address = local == null ? "" : URI.create(local).getHost();
            var plan = ComposePlan.build(rs.getString("app_name"), rs.getString("compose_source"),
                    Map.of(), null, address, port -> port).withPrivateUrl(rs.getString("private_access_url"));
            require(Objects.equals(plan.localUrl(), local) && plan.port() == rs.getInt("expected_local_port")
                    && plan.mode().equals(rs.getString("desired_access_mode")), "App access settings are inconsistent.");
            if (rs.getBoolean("owner_managed")) plan = plan.ownerYaml();
            String template = rs.getString("catalog_app_id");
            return new Registration(id, instance, plan, rs.getString("compose_checksum"),
                    template.isEmpty() ? null : template, rs.getString("revision"));
        }, id, id, instance, directory.toString(), project);
        require(rows.size() == 1, "This app is not registered to this installation.");
        return rows.getFirst();
    }

    record Preferences(boolean hiddenFromHome, boolean automaticRepair) {}

    void commit(Registration next, String expectedRevision, Path directory, String project, Preferences restored) {
        var p = next.plan();
        String now = Instant.now().toString();
        String id = next.id();
        String local = p.localUrl();
        transaction.executeWithoutResult(tx -> {
            if (expectedRevision == null) {
                db.update("""
                    insert into installed_apps(app_id, app_instance_id, app_name, status, runtime_path,
                      compose_project, installed_at, catalog_app_id, autark_os_instance_id,
                      runtime_path_or_hash, install_state, ownership_status, created_at, updated_at,
                      compose_source, compose_checksum, revision, owner_managed)
                    values(?,?,?,'Installed',?,?,?,?,?,?,'installed','owned',?,?,?,?,?,?)
                    """, id, id, p.name(), directory.toString(), project, now,
                        Objects.toString(next.template(), ""), next.instance(), directory.toString(),
                        now, now, p.editableYaml(), next.checksum(), next.revision(), p.ownerManaged());
                if (restored == null || !restored.hiddenFromHome()) {
                    db.update("insert into app_launchers(launcher_id,name,app_id,app_instance_id,owner_instance_id) values(?,?,?,?,?)",
                            id, p.name(), id, id, next.instance());
                }
            } else {
                require(db.update("""
                    update installed_apps set app_name=?, updated_at=?, compose_source=?,
                      compose_checksum=?, revision=?, owner_managed=? where app_id=? and autark_os_instance_id=?
                      and revision=? and ownership_status='owned'
                    """, p.name(), now, p.editableYaml(), next.checksum(), next.revision(), p.ownerManaged(),
                        id, next.instance(), expectedRevision) == 1, "Settings changed. Review your changes again.");
                db.update("update app_launchers set name=? where launcher_id=? and app_instance_id=?", p.name(), id, id);
            }
            db.update("""
                insert into installed_app_settings(app_id,access_url,private_access_url,tailscale_enabled,
                  desired_access_mode,
                  private_access_requirement,expected_local_port,expected_protocol,auto_repair_enabled)
                values(?,?,?,?,?,?,?,'http',
                  coalesce(?,(select lower(setting_value)='true' from project_settings where setting_key='automaticRepairEnabled'),?))
                on conflict(app_id) do update set access_url=excluded.access_url,
                  private_access_url=excluded.private_access_url, tailscale_enabled=excluded.tailscale_enabled,
                  desired_access_mode=excluded.desired_access_mode, private_access_requirement=excluded.private_access_requirement,
                  expected_local_port=excluded.expected_local_port,
                  owned_private_url=case when owned_private_url=excluded.private_access_url then owned_private_url end
                """, id, local, p.privateUrl(), p.privateUrl() != null, p.mode(),
                    p.privateUrl() == null ? "disabled" : "required", p.port() == 0 ? null : p.port(),
                    restored == null ? null : restored.automaticRepair(),
                    com.autarkos.system.BetaScope.CURRENT.automaticRepairDefault());
            db.update("insert into app_events(app_id,event_type,message,created_at) values(?,?,?,?)",
                    id, expectedRevision == null ? "registered" : "settings_changed", "Saved app configuration.", now);
        });
    }

    boolean ownsLink(String id, String url) {
        return url != null && Boolean.TRUE.equals(db.queryForObject(
                "select exists(select 1 from installed_app_settings where app_id=? and owned_private_url=?)",
                Boolean.class, id, url));
    }

    void link(String id, String expected, boolean owned) {
        require(db.update("update installed_app_settings set owned_private_url=? where app_id=? and private_access_url=?",
                owned ? expected : null, id, expected) == 1, "Access changed. Check private links.");
    }

    void automaticRepair(Registration saved, boolean enabled) {
        require(db.update("""
                update installed_app_settings set auto_repair_enabled=? where app_id=? and exists (
                  select 1 from installed_apps where app_id=? and autark_os_instance_id=? and revision=?)
                """, enabled, saved.id(), saved.id(), saved.instance(), saved.revision()) == 1,
                "App settings changed. Refresh My Apps.");
    }

    void delete(Registration saved) {
        transaction.executeWithoutResult(tx -> {
            require(db.update("delete from installed_apps where app_id=? and autark_os_instance_id=? and revision=?",
                    saved.id(), saved.instance(), saved.revision()) == 1, "The app changed during removal.");
            for (String table : List.of("installed_app_settings", "app_health", "app_launchers",
                    "app_metric_samples", "app_storage_samples")) {
                db.update("delete from " + table + " where app_id=?", saved.id());
            }
        });
    }
}
