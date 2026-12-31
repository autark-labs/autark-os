-- The installation ID owns the reviewed source and the deployed files' fingerprint.
-- Runtime YAML is rendered from this source. Generated values stay in .env.
-- Access settings hold the reviewed addresses. Open links are resolved from live observations.
alter table installed_apps drop column access_url;
alter table installed_apps add column compose_source text;
alter table installed_apps add column compose_checksum text;
alter table installed_apps add column revision text;
alter table installed_apps add column owner_managed integer not null default 0;
alter table installed_app_settings add column owned_private_url text;
create unique index installed_compose_identity on installed_apps(autark_os_instance_id, compose_project)
    where compose_source is not null;
