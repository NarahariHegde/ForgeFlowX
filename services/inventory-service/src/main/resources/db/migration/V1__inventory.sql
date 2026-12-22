create table part (
    part_number   text primary key,
    name          text        not null,
    unit          text        not null,
    location      text,
    on_hand       bigint      not null check (on_hand >= 0),
    reserved      bigint      not null check (reserved >= 0),
    reorder_point bigint      not null check (reorder_point >= 0),
    created_at    timestamptz not null,
    updated_at    timestamptz not null,
    updated_by    text        not null,
    version       bigint      not null default 0,
    constraint part_reserved_within_stock check (reserved <= on_hand)
);

-- Read model of the maintenance work-order stream: parts may only be reserved for known, active work.
create table work_order (
    id                uuid primary key,
    recommendation_id uuid,
    machine_id        text,
    status            text        not null,
    updated_by        text,
    updated_at        timestamptz not null,
    version           bigint      not null
);

create table reservation (
    id            uuid primary key,
    work_order_id uuid        not null references work_order (id),
    part_number   text        not null references part (part_number),
    quantity      bigint      not null check (quantity > 0),
    status        text        not null check (status in ('RESERVED', 'CONSUMED', 'RELEASED')),
    reserved_by   text        not null,
    reserved_at   timestamptz not null,
    closed_at     timestamptz,
    closed_by     text
);
create index reservation_work_order on reservation (work_order_id, reserved_at);
create index reservation_open on reservation (part_number) where status = 'RESERVED';

-- Append-only ledger: every change of on_hand or reserved, with the resulting balances.
create table stock_movement (
    id             bigint generated always as identity primary key,
    part_number    text        not null references part (part_number),
    kind           text        not null check (kind in ('RECEIVED', 'ADJUSTED', 'RESERVED', 'RELEASED', 'CONSUMED')),
    quantity       bigint      not null check (quantity >= 0),
    on_hand_after  bigint      not null,
    reserved_after bigint      not null,
    work_order_id  uuid,
    note           text,
    actor          text        not null,
    occurred_at    timestamptz not null
);
create index stock_movement_part on stock_movement (part_number, id desc);
