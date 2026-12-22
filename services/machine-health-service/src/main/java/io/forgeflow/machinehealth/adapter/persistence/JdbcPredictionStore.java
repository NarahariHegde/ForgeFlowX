package io.forgeflow.machinehealth.adapter.persistence;

import io.forgeflow.machinehealth.application.port.PredictionStore;
import io.forgeflow.machinehealth.domain.AnomalyPrediction;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPredictionStore implements PredictionStore {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcPredictionStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<AnomalyPrediction> lockLatest(String machineId) {
        // Make sure there is a row to lock, also for a machine seen for the first time.
        jdbc.sql("insert into machine_prediction (machine_id) values (:id) on conflict do nothing")
                .param("id", machineId).update();
        return jdbc.sql("select payload::text from machine_prediction where machine_id = :id for update")
                .param("id", machineId)
                .query((rs, row) -> Optional.ofNullable(rs.getString(1)))
                .single()
                .map(this::read);
    }

    @Override
    public void save(AnomalyPrediction prediction) {
        jdbc.sql("""
                        update machine_prediction
                        set window_end = :windowEnd, alert_state = :alertState,
                            payload = cast(:payload as jsonb), updated_at = now()
                        where machine_id = :id""")
                .param("id", prediction.machineId())
                .param("windowEnd", prediction.windowEnd().atOffset(ZoneOffset.UTC))
                .param("alertState", prediction.alertState().wire())
                .param("payload", json.writeValueAsString(prediction))
                .update();
    }

    @Override
    public Optional<AnomalyPrediction> find(String machineId) {
        return jdbc.sql("select payload::text from machine_prediction where machine_id = :id and payload is not null")
                .param("id", machineId).query(String.class).optional().map(this::read);
    }

    @Override
    public List<AnomalyPrediction> findAll() {
        return jdbc.sql("select payload::text from machine_prediction where payload is not null order by machine_id")
                .query(String.class).list().stream().map(this::read).toList();
    }

    private AnomalyPrediction read(String payload) {
        return json.readValue(payload, AnomalyPrediction.class);
    }
}
