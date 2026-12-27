package com.analyticx.ai.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.analyticx.ai.client.PythonAnalyticsClient;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/v1")
public class ApiGatewayFallbackController {

    private final PythonAnalyticsClient pythonClient;

    public ApiGatewayFallbackController(PythonAnalyticsClient pythonClient) {
        this.pythonClient = pythonClient;
    }

    @RequestMapping({
        "/auth/**",
        "/users/**",
        "/workspaces/**",
        "/dashboards/**",
        "/visualizations/**",
        "/analytics/**",
        "/forecasting/**",
        "/simulation/**",
        "/reports/**",
        "/notifications/**",
        "/llm/**",
        "/context/**",
        "/sql-studio/**"
    })
    public ResponseEntity<byte[]> forwardToPython(
        HttpMethod method,
        HttpServletRequest request,
        @RequestHeader HttpHeaders headers,
        @RequestBody(required = false) byte[] body
    ) {
        String qs = request.getQueryString();
        String target = qs == null || qs.isBlank() ? request.getRequestURI() : request.getRequestURI() + "?" + qs;
        return pythonClient.proxyRaw(method, target, headers, body);
    }
}
