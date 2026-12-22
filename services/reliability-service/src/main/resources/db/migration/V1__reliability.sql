-- One row per maintenance case (a recommendation and the work order born from it), merged
-- from both event streams in any order. Milestones are set once and never cleared.
create table case_fact (
    recommendation_id  uuid primary key,
    machine_id         text        not null,
    facility_id        text        not null,
    alarm_at           timestamptz,
    decided_at         timestamptz,
    decision           text check (decision in ('APPROVED', 'REJECTED')),
    decided_by         text,
    work_order_id      uuid,
    priority           text,
    assignee           text,
    scheduled_for      date,
    first_scheduled_at timestamptz,
    started_at         timestamptz,
    completed_at       timestamptz,
    cancelled_at       timestamptz,
    status             text        not null,
    status_at          timestamptz not null,
    updated_at         timestamptz not null
);
create index case_fact_alarm on case_fact (alarm_at);
create index case_fact_decided on case_fact (decided_at);
create index case_fact_completed on case_fact (completed_at);
create index case_fact_machine on case_fact (machine_id);
create index case_fact_assignee on case_fact (assignee) where assignee is not null;
create index case_fact_open on case_fact (status) where completed_at is null and cancelled_at is null;

-- Event ids already applied, so a redelivered event is skipped. Pruned after the retention.
create table processed_event (
    event_id     uuid primary key,
    processed_at timestamptz not null
);
create index processed_event_age on processed_event (processed_at);
