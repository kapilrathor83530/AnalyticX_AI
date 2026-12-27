package com.analyticx.ai.client;

import java.nio.file.Path;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import com.analyticx.ai.config.AnalyticxProperties;
import com.analyticx.ai.exception.ApiException;
import com.analyticx.ai.exception.UpstreamUnavailableException;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;

@Component
public class PythonAnalyticsClient {

    private static final Logger log = LoggerFactory.getLogger(PythonAnalyticsClient.class);
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE = new ParameterizedTypeReference<>() {};

    private final RestClient pythonRestClient;
    private final AnalyticxProperties properties;

    public PythonAnalyticsClient(RestClient pythonRestClient, AnalyticxProperties properties) {
        this.pythonRestClient = pythonRestClient;
        this.properties = properties;
    }

    public Map<String, Object> probeInternalHealth() {
        return pythonRestClient.get()
            .uri("/api/v1/internal/health")
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    @Retry(name = "pythonAnalytics")
    public Map<String, Object> uploadDatasetFromFile(Path storedFile, String originalFilename, Long workspaceId) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentDispositionFormData("file", originalFilename);
        HttpEntity<FileSystemResource> filePart = new HttpEntity<>(new FileSystemResource(storedFile), fileHeaders);
        body.add("file", filePart);
        if (workspaceId != null) {
            body.add("workspace_id", String.valueOf(workspaceId));
        }

        return pythonRestClient.post()
            .uri("/api/v1/datasets/upload")
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .contentType(MediaType.MULTIPART_FORM_DATA)
            .body(body)
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    @Retry(name = "pythonAnalytics")
    public Map<String, Object> getUnderstanding(long pythonDatasetId) {
        return pythonRestClient.get()
            .uri("/api/v1/datasets/{id}/understanding", pythonDatasetId)
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    @Retry(name = "pythonAnalytics")
    public Map<String, Object> getEda(long pythonDatasetId) {
        return pythonRestClient.get()
            .uri("/api/v1/datasets/{id}/eda", pythonDatasetId)
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    @Retry(name = "pythonAnalytics")
    public Map<String, Object> getEdaReport(long pythonDatasetId) {
        return pythonRestClient.get()
            .uri("/api/v1/datasets/{id}/eda-report", pythonDatasetId)
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    public Map<String, Object> autoClean(long pythonDatasetId, boolean saveAsNewVersion) {
        return pythonRestClient.post()
            .uri("/api/v1/datasets/{id}/auto-clean", pythonDatasetId)
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("save_as_new_version", saveAsNewVersion))
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    @Retry(name = "pythonAnalytics")
    public Map<String, Object> getOrRefreshProjectInsights(long pythonDatasetId, boolean refresh) {
        if (refresh) {
            return pythonRestClient.post()
                .uri("/api/v1/project-insights/{id}/refresh", pythonDatasetId)
                .header("X-Internal-Service-Token", properties.getInternalServiceToken())
                .retrieve()
                .body(MAP_TYPE);
        }
        return pythonRestClient.get()
            .uri("/api/v1/project-insights/{id}?refresh=false", pythonDatasetId)
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "ollamaAi")
    @Bulkhead(name = "ollamaAi")
    public Map<String, Object> callAiEndpoint(String apiPath, Map<String, Object> payload) {
        return pythonRestClient.post()
            .uri(apiPath)
            .header("X-Internal-Service-Token", properties.getInternalServiceToken())
            .contentType(MediaType.APPLICATION_JSON)
            .body(payload)
            .retrieve()
            .body(MAP_TYPE);
    }

    @CircuitBreaker(name = "pythonAnalytics")
    @Bulkhead(name = "pythonAnalytics")
    public ResponseEntity<byte[]> proxyRaw(
        HttpMethod method,
        String pathWithQuery,
        HttpHeaders incomingHeaders,
        byte[] body
    ) {
        try {
            RestClient.RequestBodySpec spec = pythonRestClient.method(method)
                .uri(pathWithQuery)
                .header("X-Internal-Service-Token", properties.getInternalServiceToken());

            if (incomingHeaders != null) {
                if (incomingHeaders.getContentType() != null) {
                    spec.contentType(incomingHeaders.getContentType());
                }
                String auth = incomingHeaders.getFirst(HttpHeaders.AUTHORIZATION);
                if (auth != null && !auth.isBlank()) {
                    spec.header(HttpHeaders.AUTHORIZATION, auth);
                }
                String cookie = incomingHeaders.getFirst(HttpHeaders.COOKIE);
                if (cookie != null && !cookie.isBlank()) {
                    spec.header(HttpHeaders.COOKIE, cookie);
                }
            }
            if (body != null && body.length > 0 && method != HttpMethod.GET && method != HttpMethod.HEAD) {
                spec.body(body);
            }
            ResponseEntity<byte[]> upstream = spec.retrieve().toEntity(byte[].class);
            HttpHeaders safeHeaders = new HttpHeaders();
            if (upstream.getHeaders().getContentType() != null) {
                safeHeaders.setContentType(upstream.getHeaders().getContentType());
            }
            var setCookies = upstream.getHeaders().get(HttpHeaders.SET_COOKIE);
            if (setCookies != null && !setCookies.isEmpty()) {
                safeHeaders.put(HttpHeaders.SET_COOKIE, setCookies);
            }
            var contentDisp = upstream.getHeaders().get(HttpHeaders.CONTENT_DISPOSITION);
            if (contentDisp != null && !contentDisp.isEmpty()) {
                safeHeaders.put(HttpHeaders.CONTENT_DISPOSITION, contentDisp);
            }
            return ResponseEntity.status(upstream.getStatusCode())
                .headers(safeHeaders)
                .body(upstream.getBody());
        } catch (HttpStatusCodeException ex) {
            HttpHeaders filtered = new HttpHeaders();
            if (ex.getResponseHeaders() != null && ex.getResponseHeaders().getContentType() != null) {
                filtered.setContentType(ex.getResponseHeaders().getContentType());
            } else {
                filtered.setContentType(MediaType.APPLICATION_JSON);
            }
            return ResponseEntity.status(ex.getStatusCode())
                .headers(filtered)
                .body(ex.getResponseBodyAsByteArray());
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Python proxy failed for {} {}: {}", method, pathWithQuery, ex.getMessage());
            throw new UpstreamUnavailableException("PYTHON_ANALYTICS",
                "Analytics engine service is temporarily unavailable.");
        }
    }
}
