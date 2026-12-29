-- Existing points keep their history. Never infer their drive or folders from today's settings.
alter table app_backups add column snapshot_scope text;
