package dev.challenge.central;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CentralMockApplication {

    public static void main(String[] args) {
        SpringApplication.run(CentralMockApplication.class, args);
    }
}
