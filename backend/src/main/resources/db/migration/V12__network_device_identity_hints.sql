create table if not exists device_identity_hints (
    id text primary key,
    device_id text not null,
    brand text,
    device_type text not null,
    model_hint text,
    confidence real not null default 0,
    reason text not null,
    created_at text not null,
    foreign key(device_id) references network_devices(id)
);

create index if not exists idx_device_identity_hints_device on device_identity_hints(device_id);
create index if not exists idx_device_identity_hints_confidence on device_identity_hints(confidence desc);
