package io.forgeflow.assetregistry;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AssetRegistryApplication {

    public static void main(String[] args) {
        SpringApplication.run(AssetRegistryApplication.class, args);
    }
}
