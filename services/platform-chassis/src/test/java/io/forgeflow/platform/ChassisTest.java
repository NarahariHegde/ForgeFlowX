package io.forgeflow.platform;

import static org.assertj.core.api.Assertions.assertThat;

import io.forgeflow.platform.kafka.DeadLetterTopics;
import io.forgeflow.platform.security.RealmRoleConverter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class ChassisTest {

    @Test
    void deadLetterTopicKeepsTheVersionSuffix() {
        assertThat(DeadLetterTopics.forTopic("forgeflow.predictions.machine-anomaly.v1"))
                .isEqualTo("forgeflow.predictions.machine-anomaly.dlq.v1");
        assertThat(DeadLetterTopics.forTopic("legacy-topic")).isEqualTo("legacy-topic.dlq");
    }

    @Test
    void traceExportIsConfiguredOnlyWhenAnEndpointIsGiven() {
        String property = "management.opentelemetry.tracing.export.otlp.endpoint";
        var processor = new io.forgeflow.platform.env.PlatformDefaultsPostProcessor();

        var without = new org.springframework.mock.env.MockEnvironment().withProperty("OTLP_TRACES_ENDPOINT", " ");
        processor.postProcessEnvironment(without, new org.springframework.boot.SpringApplication());
        assertThat(without.containsProperty(property)).isFalse();
        assertThat(without.getProperty("spring.threads.virtual.enabled")).isEqualTo("true");

        var with = new org.springframework.mock.env.MockEnvironment()
                .withProperty("OTLP_TRACES_ENDPOINT", "http://collector:4318/v1/traces");
        processor.postProcessEnvironment(with, new org.springframework.boot.SpringApplication());
        assertThat(with.getProperty(property)).isEqualTo("http://collector:4318/v1/traces");
    }

    @Test
    void kafkaStaysPlainLocallyAndUsesSaslOverTlsWhenConfigured() {
        var processor = new io.forgeflow.platform.env.PlatformDefaultsPostProcessor();
        var local = new org.springframework.mock.env.MockEnvironment();
        processor.postProcessEnvironment(local, new org.springframework.boot.SpringApplication());
        assertThat(local.containsProperty("spring.kafka.security.protocol")).isFalse();

        var production = new org.springframework.mock.env.MockEnvironment()
                .withProperty("KAFKA_SECURITY_PROTOCOL", "sasl_ssl")
                .withProperty("KAFKA_SASL_USERNAME", "maintenance")
                .withProperty("KAFKA_SASL_PASSWORD", "p\"w")
                .withProperty("KAFKA_SSL_CA_FILE", "/etc/kafka/ca.crt");
        processor.postProcessEnvironment(production, new org.springframework.boot.SpringApplication());
        assertThat(production.getProperty("spring.kafka.security.protocol")).isEqualTo("SASL_SSL");
        assertThat(production.getProperty("spring.kafka.properties.sasl.mechanism")).isEqualTo("SCRAM-SHA-512");
        assertThat(production.getProperty("spring.kafka.properties.sasl.jaas.config"))
                .isEqualTo("org.apache.kafka.common.security.scram.ScramLoginModule required "
                        + "username=\"maintenance\" password=\"p\\\"w\";");
        assertThat(production.getProperty("spring.kafka.properties.ssl.truststore.type")).isEqualTo("PEM");
        assertThat(production.getProperty("spring.kafka.properties.ssl.truststore.location")).isEqualTo("/etc/kafka/ca.crt");

        var incomplete = new org.springframework.mock.env.MockEnvironment()
                .withProperty("KAFKA_SECURITY_PROTOCOL", "SASL_SSL");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> processor.postProcessEnvironment(incomplete, new org.springframework.boot.SpringApplication()))
                .hasMessageContaining("KAFKA_SASL_USERNAME");
    }

    @Test
    void realmRolesBecomeRoleAuthoritiesAndAMissingClaimMeansNone() {
        RealmRoleConverter converter = new RealmRoleConverter();
        Jwt withRoles = Jwt.withTokenValue("t").header("alg", "none").subject("s")
                .claim("realm_access", Map.of("roles", List.of("maintenance-planner", "technician"))).build();
        assertThat(converter.convert(withRoles)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_maintenance-planner", "ROLE_technician");

        Jwt without = Jwt.withTokenValue("t").header("alg", "none").subject("s").build();
        assertThat(converter.convert(without)).isEmpty();
    }
}
