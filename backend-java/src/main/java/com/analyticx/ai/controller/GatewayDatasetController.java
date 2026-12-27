package com.analyticx.ai.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.dto.JobStatusResponse;
import com.analyticx.ai.dto.JobSubmissionRequest;
import com.analyticx.ai.security.GatewayPrincipal;
import com.analyticx.ai.service.DatasetOrchestrationService;
import com.analyticx.ai.service.JobOrchestrationService;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/v1/datasets")
public class GatewayDatasetController {

    private final DatasetOrchestrationService datasetService;
    private final JobOrchestrationService jobService;
    private final PythonAnalyticsClient pythonClient;

    public GatewayDatasetController(
        DatasetOrchestrationService datasetService,
        JobOrchestrationService jobService,
        PythonAnalyticsClient pythonClient
    ) {
        this.datasetService = datasetService;
        this.jobService = jobService;
        this.pythonClient = pythonClient;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> uploadDataset(
        @RequestParam("file") MultipartFile file,
        @RequestParam(value = "workspace_id", required = false) Long workspaceId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return datasetService.uploadDataset(file, workspaceId, principal);
    }

    @PostMapping("/{datasetId}/eda/jobs")
    public ResponseEntity<Map<String, Object>> submitEdaJob(
        @PathVariable Long datasetId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        JobSubmissionRequest req = new JobSubmissionRequest(datasetId, "EDA", 7, null, Map.of());
        JobStatusResponse job = jobService.submitJob(req, principal);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobId", job.jobId());
        body.put("task_id", job.jobId());
        body.put("dataset_id", datasetId);
        body.put("state", job.state().name());
        body.put("status", job.state().name().toLowerCase());
        body.put("duplicateCoalesced", job.duplicateCoalesced());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
    }

    @PostMapping("/{datasetId}/auto-clean")
    public Map<String, Object> autoClean(
        @PathVariable Long datasetId,
        @RequestBody(required = false) Map<String, Object> payload,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        boolean saveAsNewVersion = payload != null && Boolean.TRUE.equals(payload.get("save_as_new_version"));
        return datasetService.autoCleanWithLock(datasetId, saveAsNewVersion, principal);
    }

    @RequestMapping("/{datasetId}/**")
    public ResponseEntity<byte[]> proxyDatasetSubpath(
        @PathVariable Long datasetId,
        HttpMethod method,
        HttpServletRequest request,
        @RequestHeader HttpHeaders headers,
        @RequestBody(required = false) byte[] body,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        datasetService.assertDatasetAccess(datasetId, principal);
        String target = buildPathWithQuery(request);
        ResponseEntity<byte[]> upstream = pythonClient.proxyRaw(method, target, headers, body);
        if (method == HttpMethod.POST && (target.contains("/apply-action") || target.contains("/undo"))) {
            datasetService.bumpDatasetVersionAndInvalidateCaches(datasetId);
        }
        return upstream;
    }

    @GetMapping
    public ResponseEntity<byte[]> listDatasets(
        HttpServletRequest request,
        @RequestHeader HttpHeaders headers
    ) {
        return pythonClient.proxyRaw(HttpMethod.GET, buildPathWithQuery(request), headers, null);
    }

    @GetMapping("/{datasetId}")
    public ResponseEntity<byte[]> getDataset(
        @PathVariable Long datasetId,
        HttpServletRequest request,
        @RequestHeader HttpHeaders headers,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        datasetService.assertDatasetAccess(datasetId, principal);
        return pythonClient.proxyRaw(HttpMethod.GET, buildPathWithQuery(request), headers, null);
    }

    private String buildPathWithQuery(HttpServletRequest req) {
        String qs = req.getQueryString();
        return qs == null || qs.isBlank() ? req.getRequestURI() : req.getRequestURI() + "?" + qs;
    }
}
