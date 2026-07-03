create table if not exists network_devices (
    id text primary key,
    display_name text not null,
    device_type text not null default 'UNKNOWN',
    brand text,
    model text,
    primary_ip text,
    primary_mac_address text,
    mac_vendor text,
    hostname text,
    first_seen_at text not null,
    last_seen_at text not null,
    last_scan_run_id text,
    confidence_score real not null default 0,
    claimed integer not null default 0,
    ignored integer not null default 0,
    suspicious integer not null default 0,
    notes text not null default ''
);

create index if not exists idx_network_devices_mac on network_devices(primary_mac_address);
create index if not exists idx_network_devices_ip on network_devices(primary_ip);
create index if not exists idx_network_devices_last_seen on network_devices(last_seen_at desc);

create table if not exists device_observations (
    id text primary key,
    device_id text not null,
    scan_run_id text not null,
    source text not null,
    ip text,
    mac_address text,
    mac_vendor text,
    hostname text,
    interface_name text,
    state text,
    port integer,
    protocol text,
    service_name text,
    service_product text,
    service_version text,
    raw_evidence_json text not null default '{}',
    observed_at text not null,
    confidence_contribution real not null default 0,
    foreign key(device_id) references network_devices(id)
);

create index if not exists idx_device_observations_device on device_observations(device_id);
create index if not exists idx_device_observations_scan on device_observations(scan_run_id);
