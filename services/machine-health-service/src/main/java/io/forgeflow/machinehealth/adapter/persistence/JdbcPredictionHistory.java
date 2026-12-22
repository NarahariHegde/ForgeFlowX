package io.forgeflow.machinehealth.adapter.persistence;

import io.forgeflow.machinehealth.application.port.PredictionHistory;
import io.forgeflow.machinehealth.domain.AlertState;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import io.forgeflow.machinehealth.domain.ScorePoint;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPredictionHistory implements PredictionHistory {

    private final JdbcClient jdbc;

    JdbcPredictionHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(AnomalyPrediction p) {
        jdbc.sql("""
                        insert into prediction_history (machine_id, window_end, score, threshold, alert_state,
                                                        model_version, baseline)
                        values (:machineId, :windowEnd, :score, :threshold, :alertState, :modelVersion, :baseline)
                        on conflict (machine_id, window_end) do nothing""")
                .param("machineId", p.machineId())
                .param("windowEnd", p.windowEnd().atOffset(ZoneOffset.UTC))
                .param("score", p.score())
                .param("threshold", p.threshold())
                .param("alertState", p.alertState().wire())
                .param("modelVersion", p.modelVersion())
                .param("baseline", p.baseline())
                .update();
    }

    @Override
    public List<ScorePoint> recent(String machineId, int limit) {
        return jdbc.sql("""
                        select * from (
                            select window_end, score, threshold, alert_state, model_version, baseline
                            from prediction_history
                            where machine_id = :machineId
                            order by window_end desc
                            limit :limit) newest
                        order by window_end""")
                .param("machineId", machineId)
                .param("limit", limit)
                .query((rs, row) -> new ScorePoint(
                        rs.getObject("window_end", OffsetDateTime.class).toInstant(),
                        rs.getDouble("score"),
                        rs.getDouble("threshold"),
                        AlertState.fromWire(rs.getString("alert_state")),
                        rs.getString("model_version"),
                        rs.getString("baseline")))
                .list();
    }

    @Override
    public int purgeRecordedBefore(Instant cutoff) {
        return jdbc.sql("delete from prediction_history where recorded_at < :cutoff")
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .update();
    }
}
