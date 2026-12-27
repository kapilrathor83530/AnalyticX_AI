package com.analyticx.ai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.analyticx.ai.config.AnalyticxProperties;

@SpringBootApplication
@EnableAsync
@EnableScheduling
@EnableConfigurationProperties(AnalyticxProperties.class)
public class AnalyticxGatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(AnalyticxGatewayApplication.class, args);
    }
}
