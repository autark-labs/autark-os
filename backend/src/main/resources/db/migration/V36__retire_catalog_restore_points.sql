-- Native copies have their own metadata at the backup destination.
drop table if exists app_backups;
delete from project_settings where setting_key = 'backupDestinationHistory';
