package com.analyticx.ai.controller;

import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.analyticx.ai.dto.JobStatusResponse;
import com.analyticx.ai.dto.JobSubmissionRequest;
import com.analyticx.ai.security.GatewayPrincipal;
import com.analyticx.ai.service.JobOrchestrationService;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/jobs")
public class JobController {

    private final JobOrchestrationService jobOrchestrationService;

    public JobController(JobOrchestrationService jobOrchestrationService) {
        this.jobOrchestrationService = jobOrchestrationService;
    }

    @PostMapping
    public ResponseEntity<JobStatusResponse> submitJob(
        @Valid @RequestBody JobSubmissionRequest request,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        JobStatusResponse created = jobOrchestrationService.submitJob(request, principal);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(created);
    }

    @GetMapping
    public Page<JobStatusResponse> listJobs(
        @RequestParam(required = false) Long datasetId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return jobOrchestrationService.listJobs(datasetId, principal, page, size);
    }

    @GetMapping("/{jobId}")
    public JobStatusResponse getStatus(
        @PathVariable String jobId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return jobOrchestrationService.getJobStatus(jobId, principal);
    }

    @GetMapping(value = "/{jobId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(
        @PathVariable String jobId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return jobOrchestrationService.subscribeEvents(jobId, principal);
    }

    @PostMapping("/{jobId}/cancel")
    public JobStatusResponse cancelJob(
        @PathVariable String jobId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return jobOrchestrationService.cancelJob(jobId, principal);
    }

    @PostMapping("/{jobId}/retry")
    public ResponseEntity<JobStatusResponse> retryJob(
        @PathVariable String jobId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
            .body(jobOrchestrationService.retryJob(jobId, principal));
    }

    @GetMapping("/{jobId}/result")
    public Map<String, Object> getResult(
        @PathVariable String jobId,
        @AuthenticationPrincipal GatewayPrincipal principal
    ) {
        return jobOrchestrationService.getJobResult(jobId, principal);
    }
}
