-- Transactional outbox (platform-chassis). Service migrations start at V1.
create table outbox (
    id           bigint generated always as identity primary key,
    topic        text        not null,
    msg_key      text        not null,
    payload      jsonb       not null,
    created_at   timestamptz not null default now(),
    published_at timestamptz
);
create index outbox_unpublished on outbox (id) where published_at is null;
create index outbox_published_at on outbox (published_at) where published_at is not null;
