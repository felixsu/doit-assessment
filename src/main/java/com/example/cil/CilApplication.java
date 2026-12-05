package com.example.cil;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Customer Identity &amp; Lifecycle PBC: one deployable, internally modular (DESIGN.md section 7). */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class CilApplication {

    public static void main(String[] args) {
        SpringApplication.run(CilApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
