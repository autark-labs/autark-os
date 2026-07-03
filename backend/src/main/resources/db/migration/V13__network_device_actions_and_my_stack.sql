alter table network_devices add column cloud_dependency_risk text not null default 'UNKNOWN';
alter table network_devices add column replacement_candidate integer not null default 0;
alter table network_devices add column replacement_summary text not null default '';
alter table network_devices add column replacement_status text not null default 'NOT_REVIEWED';
alter table network_devices add column updated_at text;

create table if not exists my_stack_items (
    id text primary key,
    stack_item_type text not null,
    linked_device_id text,
    display_name text not null,
    category text not null,
    brand text,
    device_type text,
    last_seen_at text,
    cloud_dependency_risk text not null default 'UNKNOWN',
    replacement_candidate integer not null default 0,
    replacement_summary text not null default '',
    replacement_status text not null default 'NOT_REVIEWED',
    notes text not null default '',
    created_at text not null,
    updated_at text not null,
    foreign key(linked_device_id) references network_devices(id)
);

create unique index if not exists idx_my_stack_items_linked_device on my_stack_items(linked_device_id) where linked_device_id is not null;
create index if not exists idx_my_stack_items_category on my_stack_items(category);
