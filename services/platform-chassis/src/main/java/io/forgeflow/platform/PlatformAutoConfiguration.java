package io.forgeflow.platform;

import io.forgeflow.platform.kafka.PlatformKafkaConfiguration;
import io.forgeflow.platform.outbox.JdbcOutbox;
import io.forgeflow.platform.outbox.Outbox;
import io.forgeflow.platform.outbox.OutboxProperties;
import io.forgeflow.platform.outbox.OutboxRelay;
import io.forgeflow.platform.security.PlatformSecurityConfiguration;
import io.forgeflow.platform.web.PlatformExceptionHandler;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
@Import({PlatformSecurityConfiguration.class, PlatformKafkaConfiguration.class, PlatformExceptionHandler.class})
public class PlatformAutoConfiguration {

    /** Injected wherever "now" matters, so time is controllable in tests. */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean
    Outbox outbox(JdbcClient jdbc, JsonMapper json) {
        return new JdbcOutbox(jdbc, json);
    }

    @Bean
    @ConditionalOnProperty(name = "forgeflow.outbox.relay-enabled", matchIfMissing = true)
    OutboxRelay outboxRelay(JdbcClient jdbc, PlatformTransactionManager transactionManager,
                            KafkaOperations<String, String> kafka, OutboxProperties properties,
                            MeterRegistry metrics) {
        return new OutboxRelay(jdbc, new TransactionTemplate(transactionManager), kafka, properties, metrics);
    }
}
