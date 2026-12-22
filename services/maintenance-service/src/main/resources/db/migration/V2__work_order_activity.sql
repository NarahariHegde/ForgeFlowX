-- Who did what to a work order, and when: one row per step, written in the same transaction
-- as the step itself. Append-only; work_order keeps only the current state.
create table work_order_activity (
    work_order_id uuid        not null references work_order (id),
    -- The work order's version after the step (0 = opened). Unique per work order, because
    -- every step passes the optimistic lock on work_order.version.
    sequence      bigint      not null,
    kind          text        not null check (kind in ('OPENED', 'SCHEDULED', 'RESCHEDULED', 'STARTED',
                                                       'COMPLETED', 'CANCELLED')),
    status        text        not null check (status in ('OPEN', 'SCHEDULED', 'IN_PROGRESS', 'COMPLETED',
                                                         'CANCELLED')),
    actor         text        not null,
    occurred_at   timestamptz not null,
    assignee      text,
    scheduled_for date,
    note          text,
    primary key (work_order_id, sequence)
);

-- "What changed recently" lists.
create index work_order_updated on work_order (updated_at desc);

-- Work orders from before this table: what is known is when each was opened and its latest step.
insert into work_order_activity (work_order_id, sequence, kind, status, actor, occurred_at)
select id, 0, 'OPENED', 'OPEN', 'system:recommendation-intake', created_at
from work_order;

insert into work_order_activity (work_order_id, sequence, kind, status, actor, occurred_at, assignee,
                                 scheduled_for, note)
select id, version,
       case status
           when 'SCHEDULED' then 'SCHEDULED'
           when 'IN_PROGRESS' then 'STARTED'
           when 'COMPLETED' then 'COMPLETED'
           else 'CANCELLED'
       end,
       status, updated_by, updated_at, assignee, scheduled_for, closing_note
from work_order
where version > 0;
