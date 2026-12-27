package com.analyticx.ai.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.domain.AiConversationEntity;
import com.analyticx.ai.domain.DatasetRegistryEntity;
import com.analyticx.ai.infra.CacheProvider;
import com.analyticx.ai.repository.AiConversationRepository;
import com.analyticx.ai.security.GatewayPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Service
public class AiOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(AiOrchestrationService.class);

    private final PythonAnalyticsClient pythonClient;
    private final DatasetOrchestrationService datasetOrchestrationService;
    private final CacheProvider cacheProvider;
    private final AiConversationRepository conversationRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public AiOrchestrationService(
        PythonAnalyticsClient pythonClient,
        DatasetOrchestrationService datasetOrchestrationService,
        CacheProvider cacheProvider,
        AiConversationRepository conversationRepository,
        AuditService auditService,
        ObjectMapper objectMapper,
        MeterRegistry meterRegistry
    ) {
        this.pythonClient = pythonClient;
        this.datasetOrchestrationService = datasetOrchestrationService;
        this.cacheProvider = cacheProvider;
        this.conversationRepository = conversationRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    public Map<String, Object> executeCachedAiRequest(
        String pythonEndpointPath,
        Long datasetId,
        String promptSummary,
        Map<String, Object> payload,
        GatewayPrincipal principal
    ) {
        int datasetVersion = 1;
        if (datasetId != null) {
            DatasetRegistryEntity ds = datasetOrchestrationService.assertDatasetAccess(datasetId, principal);
            datasetVersion = ds.getVersion();
        }

        String cacheKey = buildFingerprintKey(datasetId, datasetVersion, pythonEndpointPath, payload);
        Optional<String> cached = cacheProvider.get(cacheKey);
        if (cached.isPresent()) {
            try {
                Map<String, Object> result = new HashMap<>(objectMapper.readValue(cached.get(), new TypeReference<>() {}));
                result.put("gateway_cached", true);
                persistConversation(principal, datasetId, promptSummary, String.valueOf(result.getOrDefault("answer", "")), true, 0L);
                return result;
            } catch (Exception ignore) {}
        }

        Timer.Sample timer = Timer.start(meterRegistry);
        long t0 = System.currentTimeMillis();
        try {
            Map<String, Object> response = pythonClient.callAiEndpoint(pythonEndpointPath, payload);
            long latency = System.currentTimeMillis() - t0;
            if (response != null) {
                try {
                    cacheProvider.put(cacheKey, objectMapper.writeValueAsString(response), Duration.ofMinutes(15));
                } catch (Exception ignore) {}
                persistConversation(principal, datasetId, promptSummary,
                    String.valueOf(response.getOrDefault("answer", response.getOrDefault("reply", ""))), false, latency);
                return response;
            }
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - t0;
            log.warn("AI orchestration fallback triggered for endpoint={} datasetId={}: {}",
                pythonEndpointPath, datasetId, ex.getMessage());
            auditService.record(principal != null ? principal.userId() : "anonymous",
                "AI_DEGRADED_FALLBACK", "AI", String.valueOf(datasetId), 503, ex.getMessage());
            return buildGracefulFallbackResponse(datasetId, ex.getMessage(), latency);
        } finally {
            timer.stop(meterRegistry.timer("analyticx.ai.duration", "endpoint", pythonEndpointPath));
        }
        return buildGracefulFallbackResponse(datasetId, "Empty AI response", 0L);
    }

    private Map<String, Object> buildGracefulFallbackResponse(Long datasetId, String reason, long latencyMs) {
        Map<String, Object> fallback = new HashMap<>();
        fallback.put("degraded", true);
        fallback.put("dataset_id", datasetId);
        fallback.put("answer", "The local AI reasoning service (Ollama) is temporarily busy or unavailable. Deterministic Python profiling, EDA statistics, and charts remain fully available.");
        fallback.put("explanation", fallback.get("answer"));
        fallback.put("reply", fallback.get("answer"));
        fallback.put("used_llm", false);
        fallback.put("latency_ms", latencyMs);
        fallback.put("fallback_reason", reason != null ? reason : "unavailable");
        fallback.put("charts", java.util.List.of());
        return fallback;
    }

    private void persistConversation(
        GatewayPrincipal principal,
        Long datasetId,
        String promptSummary,
        String answer,
        boolean cached,
        long latencyMs
    ) {
        if (datasetId == null || promptSummary == null || promptSummary.isBlank()) {
            return;
        }
        try {
            AiConversationEntity conv = new AiConversationEntity();
            conv.setOwnerUserId(principal != null ? principal.userId() : "anonymous");
            conv.setDatasetId(datasetId);
            conv.setQuestion(promptSummary);
            conv.setAnswer(answer == null ? "" : answer);
            conv.setModelUsed("ollama-local");
            conv.setCachedResponse(cached);
            conv.setLatencyMs(latencyMs);
            conversationRepository.save(conv);
        } catch (Exception ex) {
            log.debug("Failed saving AI conversation history: {}", ex.getMessage());
        }
    }

    private String buildFingerprintKey(Long datasetId, int version, String endpoint, Map<String, Object> payload) {
        try {
            String raw = endpoint + "|" + objectMapper.writeValueAsString(payload);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            String prefix = datasetId != null ? ("ds:" + datasetId + ":v" + version + ":") : "ds:global:";
            return prefix + "ai:" + HexFormat.of().formatHex(hash).substring(0, 24);
        } catch (Exception ex) {
            return "ds:" + datasetId + ":ai:" + System.nanoTime();
        }
    }
}
