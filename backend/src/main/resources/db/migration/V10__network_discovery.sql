create table if not exists network_scan_runs (
    id text primary key,
    started_at text not null,
    completed_at text,
    status text not null,
    scan_mode text not null,
    subnet text not null,
    interface_name text not null,
    requested_by text not null,
    error_message text,
    summary_json text not null default '{}'
);

create index if not exists idx_network_scan_runs_started_at on network_scan_runs(started_at desc);
create index if not exists idx_network_scan_runs_status on network_scan_runs(status);
