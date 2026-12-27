package com.analyticx.ai.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.analyticx.ai.dto.SystemDiagnosticsResponse;
import com.analyticx.ai.service.SystemDiagnosticsService;

@RestController
@RequestMapping("/api/v1")
public class DiagnosticsController {

    private final SystemDiagnosticsService diagnosticsService;

    public DiagnosticsController(SystemDiagnosticsService diagnosticsService) {
        this.diagnosticsService = diagnosticsService;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        SystemDiagnosticsResponse diag = diagnosticsService.collectDiagnostics(false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "ok");
        out.put("gateway", "java-spring-boot");
        out.put("infraMode", diag.infraMode());
        out.put("queueDepth", diag.queueDepth());
        out.put("heapUsedMb", diag.heapUsedMb());
        return out;
    }

    @GetMapping("/system/diagnostics")
    public SystemDiagnosticsResponse diagnostics(@RequestParam(defaultValue = "true") boolean probe) {
        return diagnosticsService.collectDiagnostics(probe);
    }
}
