-- Latest accepted prediction per machine. The row doubles as the per-machine lock
-- that serializes prediction handling across service instances.
create table machine_prediction (
    machine_id  text primary key,
    window_end  timestamptz,
    alert_state text,
    payload     jsonb,
    updated_at  timestamptz not null default now()
);

create table recommendation (
    id            uuid primary key,
    machine_id    text        not null,
    facility_id   text        not null,
    status        text        not null check (status in ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    summary       text        not null,
    evidence      jsonb       not null,
    created_at    timestamptz not null,
    decided_by    text,
    decided_at    timestamptz,
    decision_note text,
    version       bigint      not null default 0,
    check ((status = 'PENDING_APPROVAL') = (decided_by is null))
);
-- The invariant "at most one recommendation awaiting a decision per machine" lives in the database.
create unique index recommendation_one_pending_per_machine on recommendation (machine_id)
    where status = 'PENDING_APPROVAL';
create index recommendation_status_created on recommendation (status, created_at desc);
