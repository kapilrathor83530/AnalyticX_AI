package com.analyticx.ai.controller;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.domain.JobState;
import com.analyticx.ai.dto.JobStatusResponse;
import com.analyticx.ai.dto.JobSubmissionRequest;
import com.analyticx.ai.security.GatewayPrincipal;
import com.analyticx.ai.service.AiOrchestrationService;
import com.analyticx.ai.service.DatasetOrchestrationService;
import com.analyticx.ai.service.JobOrchestrationService;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/v1")
public class GatewayAiController {

    private final AiOrchestrationService aiService;
    private final DatasetOrchestrationService datasetService;
    private final JobOrchestrationService jobService;
    private final PythonAnalyticsClient pythonClient;

    public GatewayAiController(
        AiOrchestrationService aiService,
        DatasetOrchestrationService datasetService,
        JobOrchestrationService jobService,
        PythonAnalyticsClient pythonClient
    ) {
        this.aiService = aiService;
        this.datasetService = datasetService;
        this.jobService = jobService;
        this.pythonClient = pythonClient;
    }

    @PostMapping("/agents/query")
    public Map<String, Object> agentQuery(
        @RequestBody Map<String, Object> payload,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        Long dsId = toLong(payload.get("dataset_id"));
        String question = String.valueOf(payload.getOrDefault("question", ""));
        return aiService.executeCachedAiRequest("/api/v1/agents/query", dsId, question, payload, principal);
    }

    @PostMapping("/agents/business-chat")
    public Map<String, Object> businessChat(
        @RequestBody Map<String, Object> payload,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        Long dsId = toLong(payload.get("dataset_id"));
        String prompt = extractLastMessage(payload);
        return aiService.executeCachedAiRequest("/api/v1/agents/business-chat", dsId, prompt, payload, principal);
    }

    @PostMapping("/agents/execute-task")
    public Map<String, Object> executeTask(
        @RequestBody Map<String, Object> payload,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        Long dsId = toLong(payload.get("dataset_id"));
        String task = String.valueOf(payload.getOrDefault("task", payload.getOrDefault("question", "")));
        return aiService.executeCachedAiRequest("/api/v1/agents/execute-task", dsId, task, payload, principal);
    }

    @PostMapping("/project-insights/{datasetId}/jobs")
    public ResponseEntity<Map<String, Object>> submitInsightsJob(
        @PathVariable Long datasetId,
        @RequestParam(defaultValue = "false") boolean refresh,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        String idemKey = (principal != null ? principal.userId() : "anonymous") + ":" + datasetId + ":PROJECT_INSIGHTS:" + refresh;
        JobSubmissionRequest req = new JobSubmissionRequest(
            datasetId,
            "PROJECT_INSIGHTS",
            6,
            idemKey,
            Map.of("refresh", refresh)
        );
        JobStatusResponse job = jobService.submitJob(req, principal);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobId", job.jobId());
        body.put("task_id", job.jobId());
        body.put("dataset_id", datasetId);
        body.put("state", job.state().name());
        body.put("status", mapPythonCompatStatus(job.state()));
        body.put("duplicateCoalesced", job.duplicateCoalesced());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
    }

    @GetMapping("/project-insights/{datasetId}/jobs/{jobId}")
    public Map<String, Object> getInsightsJobStatus(
        @PathVariable Long datasetId,
        @PathVariable String jobId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        JobStatusResponse status = jobService.getJobStatus(jobId, principal);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("jobId", status.jobId());
        res.put("task_id", status.jobId());
        res.put("dataset_id", status.datasetId());
        res.put("state", status.state().name());
        res.put("status", mapPythonCompatStatus(status.state()));
        res.put("progress", status.progress());
        res.put("stage", status.currentStage());
        res.put("error", status.errorMessage());
        if (status.state() == JobState.COMPLETED) {
            res.put("result", jobService.getJobResult(jobId, principal).get("result"));
        }
        return res;
    }

    @PostMapping("/project-insights/{datasetId}/chat")
    public Map<String, Object> projectInsightsChat(
        @PathVariable Long datasetId,
        @RequestBody Map<String, Object> payload,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        String prompt = String.valueOf(payload.getOrDefault("question", extractLastMessage(payload)));
        return aiService.executeCachedAiRequest(
            "/api/v1/project-insights/" + datasetId + "/chat", datasetId, prompt, payload, principal);
    }

    @RequestMapping({"/project-insights/{datasetId}", "/project-insights/{datasetId}/**"})
    public ResponseEntity<byte[]> proxyProjectInsights(
        @PathVariable Long datasetId,
        HttpMethod method,
        HttpServletRequest request,
        @RequestHeader HttpHeaders headers,
        @RequestBody(required = false) byte[] body,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        datasetService.assertDatasetAccess(datasetId, principal);
        String qs = request.getQueryString();
        String uri = qs == null || qs.isBlank() ? request.getRequestURI() : request.getRequestURI() + "?" + qs;
        return pythonClient.proxyRaw(method, uri, headers, body);
    }

    @PostMapping("/copilot/chat")
    public Map<String, Object> copilotChat(
        @RequestBody Map<String, Object> payload,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        Long dsId = null;
        if (payload.get("context") instanceof Map<?, ?> ctx) {
            dsId = toLong(ctx.get("dataset_id"));
        }
        String prompt = extractLastMessage(payload);
        return aiService.executeCachedAiRequest("/api/v1/copilot/chat", dsId, prompt, payload, principal);
    }

    @RequestMapping({"/copilot/**"})
    public ResponseEntity<byte[]> proxyCopilotOther(
        HttpMethod method,
        HttpServletRequest request,
        @RequestHeader HttpHeaders headers,
        @RequestBody(required = false) byte[] body
    ) {
        String qs = request.getQueryString();
        String uri = qs == null || qs.isBlank() ? request.getRequestURI() : request.getRequestURI() + "?" + qs;
        return pythonClient.proxyRaw(method, uri, headers, body);
    }

    private String mapPythonCompatStatus(JobState state) {
        return switch (state) {
            case COMPLETED -> "completed";
            case FAILED -> "failed";
            case CANCELLED -> "cancelled";
            case QUEUED -> "queued";
            default -> "running";
        };
    }

    private Long toLong(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignore) {}
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String extractLastMessage(Map<String, Object> payload) {
        if (payload.get("messages") instanceof List<?> msgs && !msgs.isEmpty()) {
            Object last = msgs.get(msgs.size() - 1);
            if (last instanceof Map<?, ?> m) {
                Object content = ((Map<String, Object>) m).get("content");
                if (content != null) {
                    return String.valueOf(content);
                }
            }
        }
        return "";
    }
}
