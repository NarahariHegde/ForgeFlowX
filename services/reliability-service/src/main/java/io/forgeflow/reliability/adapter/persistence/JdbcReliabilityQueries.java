package io.forgeflow.reliability.adapter.persistence;

import io.forgeflow.reliability.application.port.ReliabilityQueries;
import io.forgeflow.reliability.domain.DailyCount;
import io.forgeflow.reliability.domain.MachineReliability;
import io.forgeflow.reliability.domain.Period;
import io.forgeflow.reliability.domain.ReliabilitySummary;
import io.forgeflow.reliability.domain.TechnicianPerformance;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * KPIs aggregated in the database. Each case contributes to a measure when the measure's
 * closing milestone falls in the period: decisions by decided_at, repairs by completed_at.
 */
@Repository
class JdbcReliabilityQueries implements ReliabilityQueries {

    /** Case facts with their durations (hours) and period membership worked out once. */
    private static final String FACTS = """
            (select f.*,
                    f.alarm_at >= :start and f.alarm_at < :end         as in_alarm,
                    f.decided_at >= :start and f.decided_at < :end     as in_decided,
                    f.completed_at >= :start and f.completed_at < :end as in_completed,
                    f.cancelled_at >= :start and f.cancelled_at < :end as in_cancelled,
                    extract(epoch from f.decided_at - f.alarm_at) / 3600     as h_decision,
                    extract(epoch from f.completed_at - f.started_at) / 3600 as h_repair,
                    extract(epoch from f.completed_at - f.alarm_at) / 3600   as h_fixed,
                    case when f.scheduled_for is null then null
                         when cast(coalesce(f.started_at, f.completed_at) at time zone 'UTC' as date)
                              <= f.scheduled_for then 1.0 else 0.0 end        as on_time
               from case_fact f) c""";

    private final JdbcClient jdbc;

    JdbcReliabilityQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ReliabilitySummary summary(Period period) {
        return jdbc.sql("""
                        select count(*) filter (where in_alarm)                         as alarms,
                               count(*) filter (where in_decided)                       as decided,
                               count(*) filter (where in_decided and decision = 'APPROVED') as approved,
                               count(*) filter (where in_decided and decision = 'REJECTED') as rejected,
                               count(*) filter (where in_completed)                     as completed,
                               count(*) filter (where in_cancelled)                     as cancelled,
                               count(*) filter (where work_order_id is not null
                                                  and completed_at is null and cancelled_at is null) as open_work,
                               count(*) filter (where status = 'SCHEDULED' and scheduled_for < :today
                                                  and completed_at is null and cancelled_at is null) as overdue_now,
                               round(avg(h_decision) filter (where in_decided), 1)        as mean_decision,
                               round(cast(percentile_cont(0.5) within group (order by cast(h_decision as float8))
                                          filter (where in_decided) as numeric), 1)        as median_decision,
                               round(avg(h_repair) filter (where in_completed), 1)        as mean_repair,
                               round(avg(h_fixed) filter (where in_completed), 1)         as mean_fixed,
                               round(avg(on_time) filter (where in_completed), 3)         as on_time_rate
                        from\s""" + FACTS)
                .param("start", Rows.param(period.start()))
                .param("end", Rows.param(period.end()))
                .param("today", period.to())
                .query((rs, row) -> {
                    long decided = rs.getLong("decided");
                    long approved = rs.getLong("approved");
                    return new ReliabilitySummary(period.days(), period.from(), period.to(),
                            rs.getLong("alarms"), decided, approved, rs.getLong("rejected"),
                            decided == 0 ? null : Math.round(1000.0 * approved / decided) / 1000.0,
                            rs.getLong("completed"), rs.getLong("cancelled"),
                            rs.getLong("open_work"), rs.getLong("overdue_now"),
                            Rows.nullableDouble(rs, "mean_decision"), Rows.nullableDouble(rs, "median_decision"),
                            Rows.nullableDouble(rs, "mean_repair"), Rows.nullableDouble(rs, "mean_fixed"),
                            Rows.nullableDouble(rs, "on_time_rate"));
                })
                .single();
    }

    @Override
    public List<DailyCount> trend(Period period) {
        return jdbc.sql("""
                        with days as (
                            select cast(g as date) as day
                            from generate_series(cast(:from as timestamp), cast(:to as timestamp), interval '1 day') g),
                        alarms as (
                            select cast(alarm_at at time zone 'UTC' as date) as day, count(*) as n
                            from case_fact where alarm_at >= :start and alarm_at < :end group by 1),
                        completed as (
                            select cast(completed_at at time zone 'UTC' as date) as day, count(*) as n
                            from case_fact where completed_at >= :start and completed_at < :end group by 1)
                        select days.day, coalesce(alarms.n, 0) as alarms, coalesce(completed.n, 0) as completed
                        from days
                        left join alarms using (day)
                        left join completed using (day)
                        order by days.day""")
                .param("from", period.from())
                .param("to", period.to())
                .param("start", Rows.param(period.start()))
                .param("end", Rows.param(period.end()))
                .query((rs, row) -> new DailyCount(rs.getObject("day", LocalDate.class),
                        rs.getLong("alarms"), rs.getLong("completed")))
                .list();
    }

    @Override
    public List<MachineReliability> machines(Period period, int limit) {
        return jdbc.sql("""
                        select machine_id,
                               coalesce(max(facility_id) filter (where facility_id <> 'unknown'), 'unknown')
                                                                          as facility_id,
                               count(*) filter (where in_alarm)          as alarms,
                               count(*) filter (where in_completed)      as completed,
                               round(coalesce(sum(h_repair) filter (where in_completed), 0), 1) as repair_hours,
                               case when count(*) filter (where in_alarm) >= 2 then round(
                                   extract(epoch from max(alarm_at) filter (where in_alarm)
                                                      - min(alarm_at) filter (where in_alarm)) / 3600
                                   / (count(*) filter (where in_alarm) - 1), 1) end as between_alarms,
                               max(alarm_at) filter (where alarm_at < :end) as last_alarm_at
                        from\s""" + FACTS + """

                        group by machine_id
                        having count(*) filter (where in_alarm or in_completed) > 0
                        order by alarms desc, repair_hours desc, machine_id
                        limit :limit""")
                .param("start", Rows.param(period.start()))
                .param("end", Rows.param(period.end()))
                .param("limit", limit)
                .query((rs, row) -> new MachineReliability(rs.getString("machine_id"), rs.getString("facility_id"),
                        rs.getLong("alarms"), rs.getLong("completed"), rs.getDouble("repair_hours"),
                        Rows.nullableDouble(rs, "between_alarms"), Rows.instant(rs, "last_alarm_at")))
                .list();
    }

    @Override
    public List<TechnicianPerformance> technicians(Period period) {
        return jdbc.sql("""
                        select assignee,
                               count(*) filter (where status = 'SCHEDULED'
                                                  and completed_at is null and cancelled_at is null) as scheduled,
                               count(*) filter (where status = 'IN_PROGRESS'
                                                  and completed_at is null and cancelled_at is null) as in_progress,
                               count(*) filter (where in_completed)                   as completed,
                               round(avg(h_repair) filter (where in_completed), 1)     as mean_repair,
                               round(avg(on_time) filter (where in_completed), 3)      as on_time_rate
                        from\s""" + FACTS + """

                        where assignee is not null
                        group by assignee
                        order by completed desc, assignee""")
                .param("start", Rows.param(period.start()))
                .param("end", Rows.param(period.end()))
                .query((rs, row) -> new TechnicianPerformance(rs.getString("assignee"),
                        rs.getLong("scheduled"), rs.getLong("in_progress"), rs.getLong("completed"),
                        Rows.nullableDouble(rs, "mean_repair"), Rows.nullableDouble(rs, "on_time_rate")))
                .list();
    }
}
