package io.forgeflow.machinehealth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class MachineHealthApplication {

    public static void main(String[] args) {
        SpringApplication.run(MachineHealthApplication.class, args);
    }
}
