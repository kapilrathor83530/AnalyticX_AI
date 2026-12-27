package com.analyticx.ai.config;

import java.time.Duration;

import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class WebClientConfig {

    @Bean
    public RestClient pythonRestClient(AnalyticxProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.getPythonConnectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.getPythonReadTimeoutMs()));
        return RestClient.builder()
            .baseUrl(properties.getPythonServiceUrl())
            .requestFactory(factory)
            .build();
    }

    @Bean
    public RestClientCustomizer defaultRestClientCustomizer(AnalyticxProperties properties) {
        return builder -> {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofMillis(properties.getPythonConnectTimeoutMs()));
            factory.setReadTimeout(Duration.ofMillis(properties.getPythonReadTimeoutMs()));
            builder.requestFactory(factory);
        };
    }
}
