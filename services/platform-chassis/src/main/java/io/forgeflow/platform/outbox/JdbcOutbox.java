package io.forgeflow.platform.outbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

public class JdbcOutbox implements Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public JdbcOutbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY) // an event without its state change is a bug
    public void enqueue(String topic, String key, Object payload) {
        jdbc.sql("insert into outbox (topic, msg_key, payload) values (:topic, :key, cast(:payload as jsonb))")
                .param("topic", topic)
                .param("key", key)
                .param("payload", json.writeValueAsString(payload))
                .update();
    }
}
