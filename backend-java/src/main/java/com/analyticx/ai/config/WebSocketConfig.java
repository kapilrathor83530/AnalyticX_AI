package com.analyticx.ai.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import com.analyticx.ai.websocket.JobWebSocketHandler;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final JobWebSocketHandler handler;
    private final AnalyticxProperties properties;

    public WebSocketConfig(JobWebSocketHandler handler, AnalyticxProperties properties) {
        this.handler = handler;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        String[] origins = properties.getCorsAllowedOrigins().toArray(String[]::new);
        registry.addHandler(handler, "/ws/jobs/*").setAllowedOriginPatterns(origins);
    }
}
