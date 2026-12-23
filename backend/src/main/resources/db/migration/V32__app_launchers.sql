-- A shortcut belongs to one exact installation. Never retarget by catalog ID on reinstall.
create table app_launchers (
    launcher_id text primary key not null check (length(trim(launcher_id)) > 0),
    name text not null check (length(trim(name)) > 0),
    app_id text not null,
    app_instance_id text not null check (app_instance_id <> ''),
    owner_instance_id text not null check (owner_instance_id <> '')
);
create index idx_app_launchers_service on app_launchers(app_id, app_instance_id, owner_instance_id);
