package io.forgeflow.reliability;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ReliabilityApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReliabilityApplication.class, args);
    }
}
