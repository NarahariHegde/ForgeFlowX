package io.forgeflow.platform.env;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.util.StringUtils;

/** Adds the platform defaults with the lowest precedence, so any service setting wins. */
public class PlatformDefaultsPostProcessor implements EnvironmentPostProcessor {

    static final String OTLP_TRACES_ENDPOINT = "OTLP_TRACES_ENDPOINT";
    static final String EXPORT_ENDPOINT_PROPERTY = "management.opentelemetry.tracing.export.otlp.endpoint";

    // Kafka connection security, the same variables for every service (and the Python workers).
    static final String KAFKA_SECURITY_PROTOCOL = "KAFKA_SECURITY_PROTOCOL";   // PLAINTEXT, SSL, SASL_SSL, SASL_PLAINTEXT
    static final String KAFKA_SASL_MECHANISM = "KAFKA_SASL_MECHANISM";         // SCRAM-SHA-512 (default), SCRAM-SHA-256, PLAIN
    static final String KAFKA_SASL_USERNAME = "KAFKA_SASL_USERNAME";
    static final String KAFKA_SASL_PASSWORD = "KAFKA_SASL_PASSWORD";
    static final String KAFKA_SSL_CA_FILE = "KAFKA_SSL_CA_FILE";               // PEM file with the broker CA

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        try {
            environment.getPropertySources().addLast(
                    new ResourcePropertySource("forgeflow-platform-defaults",
                            "classpath:forgeflow-platform-defaults.properties"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // The exporter must not be configured at all when there is nowhere to send spans:
        // an empty endpoint is a start-up failure, not "tracing off".
        String endpoint = environment.getProperty(OTLP_TRACES_ENDPOINT);
        if (StringUtils.hasText(endpoint)) {
            environment.getPropertySources().addLast(
                    new MapPropertySource("forgeflow-tracing", Map.of(EXPORT_ENDPOINT_PROPERTY, endpoint.strip())));
        }
        Map<String, Object> kafka = kafkaSecurity(environment);
        if (!kafka.isEmpty()) {
            // Before the defaults file, after everything a service or the environment sets explicitly.
            environment.getPropertySources().addBefore("forgeflow-platform-defaults",
                    new MapPropertySource("forgeflow-kafka-security", kafka));
        }
    }

    /**
     * Kafka client settings for an encrypted and authenticated connection. Nothing is set for
     * PLAINTEXT (local development); in production the broker should require SASL over TLS.
     */
    static Map<String, Object> kafkaSecurity(ConfigurableEnvironment environment) {
        String protocol = environment.getProperty(KAFKA_SECURITY_PROTOCOL, "PLAINTEXT").strip().toUpperCase(Locale.ROOT);
        Map<String, Object> properties = new LinkedHashMap<>();
        if (protocol.isEmpty() || protocol.equals("PLAINTEXT")) {
            return properties;
        }
        properties.put("spring.kafka.security.protocol", protocol);
        String caFile = environment.getProperty(KAFKA_SSL_CA_FILE, "").strip();
        if (protocol.contains("SSL") && !caFile.isEmpty()) {
            properties.put("spring.kafka.properties.ssl.truststore.type", "PEM");
            properties.put("spring.kafka.properties.ssl.truststore.location", caFile);
        }
        if (protocol.startsWith("SASL")) {
            String mechanism = environment.getProperty(KAFKA_SASL_MECHANISM, "SCRAM-SHA-512").strip().toUpperCase(Locale.ROOT);
            String username = environment.getProperty(KAFKA_SASL_USERNAME, "");
            String password = environment.getProperty(KAFKA_SASL_PASSWORD, "");
            if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
                throw new IllegalStateException(KAFKA_SECURITY_PROTOCOL + "=" + protocol + " needs "
                        + KAFKA_SASL_USERNAME + " and " + KAFKA_SASL_PASSWORD);
            }
            String module = mechanism.equals("PLAIN")
                    ? "org.apache.kafka.common.security.plain.PlainLoginModule"
                    : "org.apache.kafka.common.security.scram.ScramLoginModule";
            properties.put("spring.kafka.properties.sasl.mechanism", mechanism);
            properties.put("spring.kafka.properties.sasl.jaas.config", module + " required username=\""
                    + escape(username) + "\" password=\"" + escape(password) + "\";");
        }
        return properties;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
