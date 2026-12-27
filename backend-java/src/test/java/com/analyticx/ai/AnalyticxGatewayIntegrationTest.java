package com.analyticx.ai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.domain.AnalysisJobEntity;
import com.analyticx.ai.domain.DatasetRegistryEntity;
import com.analyticx.ai.domain.JobState;
import com.analyticx.ai.repository.AnalysisJobRepository;
import com.analyticx.ai.repository.DatasetRegistryRepository;
import com.analyticx.ai.service.JobOrchestrationService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnalyticxGatewayIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AnalysisJobRepository jobRepository;
    @Autowired private DatasetRegistryRepository datasetRegistryRepository;
    @Autowired private JobOrchestrationService jobOrchestrationService;

    @MockitoBean private PythonAnalyticsClient pythonClient;

    private static final AtomicLong pyIdCounter = new AtomicLong(100);

    @BeforeEach
    void setupMocks() {
        Mockito.reset(pythonClient);
        Mockito.when(pythonClient.probeInternalHealth()).thenReturn(Map.of(
            "status", "healthy",
            "ollama", Map.of("available", true, "model", "qwen3:4b-instruct")
        ));
        Mockito.when(pythonClient.uploadDatasetFromFile(Mockito.any(Path.class), Mockito.anyString(), Mockito.any()))
            .thenAnswer(inv -> Map.of(
                "id", pyIdCounter.incrementAndGet(),
                "name", inv.getArgument(1, String.class),
                "version", 1,
                "dataset_metadata", Map.of("columns", List.of("revenue", "region"))
            ));
        Mockito.when(pythonClient.getUnderstanding(Mockito.anyLong()))
            .thenReturn(Map.of("profile", Map.of("row_count", 25, "column_count", 2)));
        Mockito.when(pythonClient.getEda(Mockito.anyLong()))
            .thenReturn(Map.of("row_count", 25, "column_count", 2, "numeric_summary", Map.of("revenue", Map.of("mean", 100.0))));
        Mockito.when(pythonClient.getEdaReport(Mockito.anyLong()))
            .thenReturn(Map.of("summary", "Verified Python EDA report"));
        Mockito.when(pythonClient.getOrRefreshProjectInsights(Mockito.anyLong(), Mockito.anyBoolean()))
            .thenReturn(Map.of("insights", List.of(Map.of("id", 1, "title", "Revenue Distribution", "confidence_score", 0.92))));
    }

    @Test
    void singleAndConcurrentDatasetUploadsPreserveIsolationAndSecurity() throws Exception {
        MockMultipartFile badExt = new MockMultipartFile("file", "../../evil.exe", "application/octet-stream", "MZ".getBytes());
        mockMvc.perform(multipart("/api/v1/datasets/upload").file(badExt).header("X-User-Id", "alice"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_FILE_UPLOAD"));

        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/v1/datasets/upload").file(emptyFile).header("X-User-Id", "alice"))
            .andExpect(status().isBadRequest());

        List<CompletableFuture<Integer>> futures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < 6; i++) {
                final int idx = i;
                futures.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        String ext = idx % 2 == 0 ? ".csv" : ".xlsx";
                        MockMultipartFile f = new MockMultipartFile("file", "sales_" + idx + ext,
                            "text/csv", ("region,revenue\nNorth," + (100 + idx)).getBytes(StandardCharsets.UTF_8));
                        MvcResult res = mockMvc.perform(multipart("/api/v1/datasets/upload")
                                .file(f).header("X-User-Id", "user_" + (idx % 2)))
                            .andExpect(status().isOk())
                            .andReturn();
                        Map<String, Object> body = objectMapper.readValue(res.getResponse().getContentAsString(), new TypeReference<>() {});
                        return ((Number) body.get("id")).intValue();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }, pool));
            }
            List<Integer> ids = futures.stream().map(CompletableFuture::join).toList();
            assertEquals(6, ids.stream().distinct().count(), "All simultaneous uploads receive distinct dataset IDs");
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void asyncJobLifecycleCoalescingResultPersistenceAndUserIsolation() throws Exception {
        long dsId = uploadCsvAs("owner_a", "orders.csv");

        String bodyJson = """
            {"datasetId": %d, "jobType": "FULL_PIPELINE", "priority": 8}
            """.formatted(dsId);

        MvcResult submitRes = mockMvc.perform(post("/api/v1/jobs")
                .header("X-User-Id", "owner_a")
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyJson))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.jobId").isNotEmpty())
            .andReturn();

        Map<String, Object> created = objectMapper.readValue(submitRes.getResponse().getContentAsString(), new TypeReference<>() {});
        String jobId = (String) created.get("jobId");

        // Isolation check: another user must be denied access to owner_a's dataset & job
        mockMvc.perform(get("/api/v1/jobs/{id}", jobId).header("X-User-Id", "intruder_b"))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/jobs")
                .header("X-User-Id", "intruder_b")
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyJson))
            .andExpect(status().isForbidden());

        // Poll until COMPLETED
        JobState finalState = awaitTerminalState(jobId, "owner_a", 5000);
        assertEquals(JobState.COMPLETED, finalState);

        // Result remains retrievable (simulating browser refresh)
        mockMvc.perform(get("/api/v1/jobs/{id}/result", jobId).header("X-User-Id", "owner_a"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.validated").value(true))
            .andExpect(jsonPath("$.result.eda.row_count").value(25))
            .andExpect(jsonPath("$.result.insights[0].title").value("Revenue Distribution"));

        // Duplicate active job coalescing when slow
        Mockito.when(pythonClient.getEda(dsId)).thenAnswer(inv -> {
            Thread.sleep(350);
            return Map.of("row_count", 25, "numeric_summary", Map.of());
        });
        String secondBody = """
            {"datasetId": %d, "jobType": "EDA", "idempotencyKey": "dup-check-%d"}
            """.formatted(dsId, dsId);

        MvcResult r1 = mockMvc.perform(post("/api/v1/jobs").header("X-User-Id", "owner_a")
                .contentType(MediaType.APPLICATION_JSON).content(secondBody))
            .andExpect(status().isAccepted()).andReturn();
        MvcResult r2 = mockMvc.perform(post("/api/v1/jobs").header("X-User-Id", "owner_a")
                .contentType(MediaType.APPLICATION_JSON).content(secondBody))
            .andExpect(status().isAccepted()).andReturn();

        Map<String, Object> m1 = objectMapper.readValue(r1.getResponse().getContentAsString(), new TypeReference<>() {});
        Map<String, Object> m2 = objectMapper.readValue(r2.getResponse().getContentAsString(), new TypeReference<>() {});
        assertEquals(m1.get("jobId"), m2.get("jobId"));
        assertEquals(true, m2.get("duplicateCoalesced"));
    }

    @Test
    void transientFailureRetriesWhileValidationErrorFailsFastWithoutRetryStorm() throws Exception {
        long dsId = uploadCsvAs("retry_user", "transient.csv");

        AtomicInteger calls = new AtomicInteger(0);
        Mockito.when(pythonClient.getUnderstanding(dsId)).thenAnswer(inv -> {
            if (calls.incrementAndGet() == 1) {
                throw new ResourceAccessException("Temporary connection reset");
            }
            return Map.of("profile", Map.of("row_count", 10));
        });

        MvcResult res = mockMvc.perform(post("/api/v1/jobs")
                .header("X-User-Id", "retry_user")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"datasetId\":" + dsId + ",\"jobType\":\"EDA\"}"))
            .andExpect(status().isAccepted()).andReturn();
        String transientJobId = (String) objectMapper.readValue(res.getResponse().getContentAsString(), Map.class).get("jobId");

        assertEquals(JobState.COMPLETED, awaitTerminalState(transientJobId, "retry_user", 5000));
        assertTrue(calls.get() >= 2, "Transient error should have been retried cleanly");

        // Permanent 422 / 400 error (e.g., invalid column request) must NOT retry repeatedly
        long dsBad = uploadCsvAs("retry_user", "invalid_col.csv");
        AtomicInteger badCalls = new AtomicInteger(0);
        Mockito.when(pythonClient.getUnderstanding(dsBad)).thenAnswer(inv -> {
            badCalls.incrementAndGet();
            throw HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Invalid column requested", HttpHeaders.EMPTY, new byte[0], null);
        });

        MvcResult badRes = mockMvc.perform(post("/api/v1/jobs")
                .header("X-User-Id", "retry_user")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"datasetId\":" + dsBad + ",\"jobType\":\"EDA\"}"))
            .andExpect(status().isAccepted()).andReturn();
        String badJobId = (String) objectMapper.readValue(badRes.getResponse().getContentAsString(), Map.class).get("jobId");

        assertEquals(JobState.FAILED, awaitTerminalState(badJobId, "retry_user", 5000));
        assertEquals(1, badCalls.get(), "Permanent HTTP 400 error must fail fast without retries");
    }

    @Test
    void workerCrashRecoveryRequeuesAndCompletesInterruptedJob() throws Exception {
        long dsId = uploadCsvAs("crash_user", "recovery.csv");

        AnalysisJobEntity crashed = new AnalysisJobEntity();
        crashed.setJobId("job_crashed_recovery_1");
        crashed.setIdempotencyKey("crash-key-1");
        crashed.setDatasetId(dsId);
        crashed.setOwnerUserId("crash_user");
        crashed.setJobType("EDA");
        crashed.setState(JobState.ANALYZING);
        crashed.setProgress(60);
        crashed.setCurrentStage("Simulating worker crash mid-analysis");
        crashed.setMaxAttempts(3);
        jobRepository.save(crashed);

        jobOrchestrationService.recoverInterruptedJobs();
        JobState recoveredState = awaitTerminalState("job_crashed_recovery_1", "crash_user", 5000);
        assertEquals(JobState.COMPLETED, recoveredState);
    }

    @Test
    void cancelAndManualRetryWorkEndToEnd() throws Exception {
        long dsId = uploadCsvAs("cancel_user", "cancel.csv");
        Mockito.when(pythonClient.getUnderstanding(dsId)).thenAnswer(inv -> {
            Thread.sleep(600);
            return Map.of("profile", Map.of("row_count", 15));
        });

        MvcResult res = mockMvc.perform(post("/api/v1/jobs")
                .header("X-User-Id", "cancel_user")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"datasetId\":" + dsId + ",\"jobType\":\"EDA\"}"))
            .andExpect(status().isAccepted()).andReturn();
        String jobId = (String) objectMapper.readValue(res.getResponse().getContentAsString(), Map.class).get("jobId");

        mockMvc.perform(post("/api/v1/jobs/{id}/cancel", jobId).header("X-User-Id", "cancel_user"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("CANCELLED"));

        // Re-enable fast response & manually retry the cancelled job
        Mockito.when(pythonClient.getUnderstanding(dsId)).thenReturn(Map.of("profile", Map.of("row_count", 15)));
        mockMvc.perform(post("/api/v1/jobs/{id}/retry", jobId).header("X-User-Id", "cancel_user"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.state").value("QUEUED"));

        assertEquals(JobState.COMPLETED, awaitTerminalState(jobId, "cancel_user", 5000));
    }

    @Test
    void ollamaUnavailableDegradesGracefullyAndAuthJwtWorks() throws Exception {
        long dsId = uploadCsvAs("ai_user", "ai_test.csv");
        Mockito.when(pythonClient.callAiEndpoint(Mockito.anyString(), Mockito.anyMap()))
            .thenThrow(new ResourceAccessException("Ollama timeout"));

        // Ollama outage should return graceful fallback JSON, not HTTP 500 crash
        mockMvc.perform(post("/api/v1/agents/query")
                .header("X-User-Id", "ai_user")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dataset_id\":" + dsId + ",\"question\":\"What drives revenue?\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.degraded").value(true))
            .andExpect(jsonPath("$.used_llm").value(false));

        // Register & login with Java JWT auth + check diagnostics + Actuator health
        mockMvc.perform(post("/api/v1/gateway-auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"analyst@analyticx.ai\",\"password\":\"Secret123!\",\"fullName\":\"Lead Analyst\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.accessToken").isNotEmpty());

        MvcResult loginRes = mockMvc.perform(post("/api/v1/gateway-auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"analyst@analyticx.ai\",\"password\":\"Secret123!\"}"))
            .andExpect(status().isOk())
            .andReturn();
        String jwt = (String) objectMapper.readValue(loginRes.getResponse().getContentAsString(), Map.class).get("accessToken");

        mockMvc.perform(get("/api/v1/gateway-auth/me").header("Authorization", "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("analyst@analyticx.ai"));

        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/v1/system/diagnostics"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pythonServiceHealthy").value(true))
            .andExpect(jsonPath("$.ollamaHealthy").value(true));
    }

    @Test
    void concurrentThroughputAndLatencyBenchmarkMeasuresRealPercentiles() throws Exception {
        int requests = 60;
        List<Long> latenciesMs = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<CompletableFuture<Void>> tasks = new ArrayList<>();
            long wallStart = System.nanoTime();
            for (int i = 0; i < requests; i++) {
                tasks.add(CompletableFuture.runAsync(() -> {
                    long t0 = System.nanoTime();
                    try {
                        mockMvc.perform(get("/api/v1/health"))
                            .andExpect(status().isOk());
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    } finally {
                        latenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
                    }
                }, pool));
            }
            tasks.forEach(CompletableFuture::join);
            long totalMs = Math.max(1L, (System.nanoTime() - wallStart) / 1_000_000L);

            List<Long> sorted = latenciesMs.stream().sorted().toList();
            long p50 = sorted.get((int) (sorted.size() * 0.50));
            long p95 = sorted.get((int) Math.min(sorted.size() - 1, sorted.size() * 0.95));
            long p99 = sorted.get((int) Math.min(sorted.size() - 1, sorted.size() * 0.99));
            double throughputRps = (requests * 1000.0) / totalMs;

            System.out.printf("JAVA_GATEWAY_BENCHMARK requests=%d totalMs=%d p50=%dms p95=%dms p99=%dms throughput=%.2freq/s%n",
                requests, totalMs, p50, p95, p99, throughputRps);

            assertEquals(requests, sorted.size());
            assertTrue(p99 < 2000, "p99 API gateway health latency should stay under 2000ms under load");
        } finally {
            pool.shutdown();
        }
    }

    private long uploadCsvAs(String userId, String filename) throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", filename, "text/csv", "region,revenue\nNorth,150\nSouth,250".getBytes(StandardCharsets.UTF_8));
        MvcResult res = mockMvc.perform(multipart("/api/v1/datasets/upload")
                .file(file).header("X-User-Id", userId))
            .andExpect(status().isOk())
            .andReturn();
        Map<String, Object> body = objectMapper.readValue(res.getResponse().getContentAsString(), new TypeReference<>() {});
        return ((Number) body.get("id")).longValue();
    }

    private JobState awaitTerminalState(String jobId, String userId, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            MvcResult r = mockMvc.perform(get("/api/v1/jobs/{id}", jobId).header("X-User-Id", userId))
                .andExpect(status().isOk())
                .andReturn();
            Map<String, Object> m = objectMapper.readValue(r.getResponse().getContentAsString(), new TypeReference<>() {});
            JobState st = JobState.valueOf((String) m.get("state"));
            if (st.isTerminal()) {
                return st;
            }
            Thread.sleep(40);
        }
        return JobState.valueOf(jobRepository.findById(jobId).map(j -> j.getState().name()).orElse("QUEUED"));
    }
}
