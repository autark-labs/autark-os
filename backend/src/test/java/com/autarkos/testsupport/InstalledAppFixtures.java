package com.autarkos.testsupport;

import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;

import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.models.InstallModels.InstallSettings;
import com.autarkos.marketplace.install.models.RuntimeModels.InstalledAppOwnershipMetadata;

/** Partial records for repository tests. Real deployments always go through ProjectRegistry. */
public record InstalledAppFixtures(JdbcTemplate db) {
    public void insert(InstalledApp app) {
        db.update("""
                insert into installed_apps(app_id,app_name,status,runtime_path,compose_project,installed_at,
                    app_instance_id,catalog_app_id,autark_os_instance_id,runtime_path_or_hash,install_state,
                    ownership_status,created_at,updated_at)
                values(?,?,?,?,?,?,'',?,'',?,?,'ownership_uncertain',?,?)
                """, app.appId(), app.appName(), app.status(), app.runtimePath(), app.composeProject(),
                app.installedAt().toString(), app.appId(), app.runtimePath(), app.status(),
                app.installedAt().toString(), app.installedAt().toString());
    }

    public void ownership(InstalledAppOwnershipMetadata owner) {
        db.update("""
                update installed_apps set app_instance_id=?,catalog_app_id=?,autark_os_instance_id=?,runtime_path_or_hash=?,
                    install_state=?,ownership_status=?,created_at=?,updated_at=? where app_id=?
                """, owner.appInstanceId(), owner.catalogAppId(), owner.autarkOsInstanceId(), owner.runtimePathOrHash(),
                owner.installState(), owner.ownershipStatus(), owner.createdAt().toString(), owner.updatedAt().toString(), owner.appId());
    }

    public void settings(String id, InstallSettings settings) {
        db.update("""
                insert or replace into installed_app_settings(app_id,access_url,private_access_url,tailscale_enabled,
                    desired_access_mode,private_access_requirement,expected_local_port,expected_protocol,
                    last_access_check_at,last_successful_access_at,last_repair_attempt_at,last_repair_status,auto_repair_enabled)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, settings.accessUrl(), settings.privateAccessUrl(), settings.tailscaleEnabled(),
                settings.desiredAccessMode(), settings.privateAccessRequirement(), settings.expectedLocalPort(),
                settings.expectedProtocol(), Objects.toString(settings.lastAccessCheckAt(), null),
                Objects.toString(settings.lastSuccessfulAccessAt(), null), Objects.toString(settings.lastRepairAttemptAt(), null),
                settings.lastRepairStatus(), settings.autoRepairEnabled());
    }
}
