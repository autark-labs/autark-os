-- Compose stores the reviewed source in installed_apps. Native schedules live in project_settings.
drop table app_settings_recovery;
alter table autark_os_jobs drop column queued_install_json;
alter table installed_app_settings drop column storage_subfolders;
alter table installed_app_settings drop column backup_enabled;
alter table installed_app_settings drop column backup_frequency;
alter table installed_app_settings drop column backup_retention;
delete from project_settings
where setting_key in ('automaticBackupsEnabled','backupFrequency','backupRetentionDays','backupTime');
