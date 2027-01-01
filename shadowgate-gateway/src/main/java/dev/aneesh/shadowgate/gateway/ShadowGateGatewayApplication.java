package dev.aneesh.shadowgate.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ShadowGateGatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(ShadowGateGatewayApplication.class, args);
    }
}
