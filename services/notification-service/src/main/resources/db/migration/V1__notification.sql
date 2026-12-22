-- What people are told. dedup_key makes every rule idempotent: a redelivered event finds its
-- notification already there and nothing is sent twice.
create table notification (
    id         uuid primary key,
    kind       text        not null,
    severity   text        not null check (severity in ('INFO', 'WARNING', 'CRITICAL')),
    title      text        not null,
    body       text        not null,
    machine_id text,
    case_id    uuid,
    audience   text        not null,
    recipient  text,
    dedup_key  text        not null unique,
    created_at timestamptz not null
);
create index notification_audience on notification (audience, created_at desc) where recipient is null;
create index notification_recipient on notification (recipient, created_at desc) where recipient is not null;
create index notification_created on notification (created_at);

-- Read state is per person: one planner reading a notification does not hide it from the others.
create table notification_read (
    notification_id uuid        not null references notification (id) on delete cascade,
    username        text        not null,
    read_at         timestamptz not null,
    primary key (notification_id, username)
);
create index notification_read_user on notification_read (username);

-- Outbound copies (e-mail, chat webhooks), sent and retried by the dispatcher.
create table delivery (
    id              bigint generated always as identity primary key,
    notification_id uuid        not null references notification (id) on delete cascade,
    channel         text        not null check (channel in ('EMAIL', 'WEBHOOK')),
    target          text        not null,
    status          text        not null check (status in ('PENDING', 'SENT', 'FAILED')),
    attempts        int         not null default 0,
    next_attempt_at timestamptz not null,
    last_error      text,
    updated_at      timestamptz not null
);
create index delivery_due on delivery (next_attempt_at) where status = 'PENDING';
create index delivery_recent on delivery (updated_at desc);

-- Projection of recommendations, so a decision that waits too long can be chased.
create table pending_recommendation (
    id          uuid primary key,
    machine_id  text        not null,
    facility_id text,
    created_at  timestamptz not null,
    decided     boolean     not null default false,
    reminded    boolean     not null default false
);
create index pending_recommendation_waiting on pending_recommendation (created_at) where not decided and not reminded;

-- Projection of work orders, so scheduled work that slips past its day can be chased.
create table scheduled_work (
    work_order_id        uuid primary key,
    recommendation_id    uuid,
    machine_id           text   not null,
    assignee             text,
    scheduled_for        date,
    status               text   not null,
    version              bigint not null,
    overdue_notified_for date
);
create index scheduled_work_due on scheduled_work (scheduled_for) where status = 'SCHEDULED';
