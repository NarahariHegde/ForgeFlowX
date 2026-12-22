-- Every accepted prediction, so people can see how a machine's score developed before an alarm.
-- Derived data with a retention (machine-health.prediction-history-retention); machine_prediction
-- stays the source of the current state.
create table prediction_history (
    machine_id    text             not null,
    window_end    timestamptz      not null,
    score         double precision not null,
    threshold     double precision not null,
    alert_state   text             not null check (alert_state in ('normal', 'suspect', 'alarm')),
    model_version text,
    baseline      text,
    -- Wall-clock time of arrival: retention is judged on this, not on event time, so a
    -- replayed stream from the past is kept like a live one.
    recorded_at   timestamptz      not null default now(),
    primary key (machine_id, window_end)
);
create index prediction_history_recorded_at on prediction_history (recorded_at);

-- The history starts with what is known: the latest prediction of each machine.
insert into prediction_history (machine_id, window_end, score, threshold, alert_state, model_version, baseline)
select machine_id, window_end, (payload ->> 'score')::double precision, (payload ->> 'threshold')::double precision,
       alert_state, payload ->> 'model_version', payload ->> 'baseline'
from machine_prediction
where payload is not null;

-- "Everything about this machine" lists.
create index recommendation_machine_created on recommendation (machine_id, created_at desc);
