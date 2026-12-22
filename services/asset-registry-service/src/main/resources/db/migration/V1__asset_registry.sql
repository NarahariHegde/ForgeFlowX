create table asset (
    machine_id    text primary key,
    facility_id   text        not null,
    name          text,
    criticality   text        not null check (criticality in ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    lifecycle     text        not null check (lifecycle in ('DISCOVERED', 'ACTIVE', 'RETIRED')),
    registered_at timestamptz not null,
    updated_at    timestamptz not null,
    updated_by    text        not null,
    version       bigint      not null default 0
);
create index asset_facility on asset (facility_id, machine_id);
