create table work_order (
    id                uuid primary key,
    -- One work order per approved recommendation: makes the event consumer idempotent.
    recommendation_id uuid        not null unique,
    machine_id        text        not null,
    facility_id       text        not null,
    summary           text        not null,
    priority          text        not null check (priority in ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    priority_basis    text        not null,
    status            text        not null check (status in ('OPEN', 'SCHEDULED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    approved_by       text        not null,
    assignee          text,
    scheduled_for     date,
    closing_note      text,
    created_at        timestamptz not null,
    updated_at        timestamptz not null,
    updated_by        text        not null,
    version           bigint      not null default 0
);
create index work_order_status_priority on work_order (status, created_at desc);
create index work_order_machine on work_order (machine_id);
