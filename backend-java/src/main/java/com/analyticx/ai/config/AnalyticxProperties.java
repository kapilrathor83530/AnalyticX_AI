package com.analyticx.ai.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "analyticx")
public class AnalyticxProperties {

    private String pythonServiceUrl = "http://127.0.0.1:8001";
    private String internalServiceToken = "analyticx-internal-dev-token";
    private int pythonConnectTimeoutMs = 5000;
    private int pythonReadTimeoutMs = 120000;
    private String jwtSecret = "change-me-in-production-use-a-long-random-string";
    private boolean requireAuth = false;
    private List<String> corsAllowedOrigins = new ArrayList<>(List.of("http://localhost:5173", "http://127.0.0.1:5173"));
    private String uploadStorageDir = "./storage/gateway-uploads";
    private long uploadMaxBytes = 209_715_200L;
    private Concurrency concurrency = new Concurrency();
    private Infra infra = new Infra();

    public String getPythonServiceUrl() { return pythonServiceUrl; }
    public void setPythonServiceUrl(String pythonServiceUrl) { this.pythonServiceUrl = pythonServiceUrl; }

    public String getInternalServiceToken() { return internalServiceToken; }
    public void setInternalServiceToken(String internalServiceToken) { this.internalServiceToken = internalServiceToken; }

    public int getPythonConnectTimeoutMs() { return pythonConnectTimeoutMs; }
    public void setPythonConnectTimeoutMs(int pythonConnectTimeoutMs) { this.pythonConnectTimeoutMs = pythonConnectTimeoutMs; }

    public int getPythonReadTimeoutMs() { return pythonReadTimeoutMs; }
    public void setPythonReadTimeoutMs(int pythonReadTimeoutMs) { this.pythonReadTimeoutMs = pythonReadTimeoutMs; }

    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }

    public boolean isRequireAuth() { return requireAuth; }
    public void setRequireAuth(boolean requireAuth) { this.requireAuth = requireAuth; }

    public List<String> getCorsAllowedOrigins() { return corsAllowedOrigins; }
    public void setCorsAllowedOrigins(List<String> corsAllowedOrigins) { this.corsAllowedOrigins = corsAllowedOrigins; }

    public String getUploadStorageDir() { return uploadStorageDir; }
    public void setUploadStorageDir(String uploadStorageDir) { this.uploadStorageDir = uploadStorageDir; }

    public long getUploadMaxBytes() { return uploadMaxBytes; }
    public void setUploadMaxBytes(long uploadMaxBytes) { this.uploadMaxBytes = uploadMaxBytes; }

    public Concurrency getConcurrency() { return concurrency; }
    public void setConcurrency(Concurrency concurrency) { this.concurrency = concurrency; }

    public Infra getInfra() { return infra; }
    public void setInfra(Infra infra) { this.infra = infra; }

    public static class Concurrency {
        private int maxConcurrentJobs = 4;
        private int jobQueueCapacity = 100;
        private int maxConcurrentOllamaCalls = 1;
        private int perUserRequestsPerMinute = 120;
        private int jobRetryMaxAttempts = 3;

        public int getMaxConcurrentJobs() { return maxConcurrentJobs; }
        public void setMaxConcurrentJobs(int maxConcurrentJobs) { this.maxConcurrentJobs = maxConcurrentJobs; }

        public int getJobQueueCapacity() { return jobQueueCapacity; }
        public void setJobQueueCapacity(int jobQueueCapacity) { this.jobQueueCapacity = jobQueueCapacity; }

        public int getMaxConcurrentOllamaCalls() { return maxConcurrentOllamaCalls; }
        public void setMaxConcurrentOllamaCalls(int maxConcurrentOllamaCalls) { this.maxConcurrentOllamaCalls = maxConcurrentOllamaCalls; }

        public int getPerUserRequestsPerMinute() { return perUserRequestsPerMinute; }
        public void setPerUserRequestsPerMinute(int perUserRequestsPerMinute) { this.perUserRequestsPerMinute = perUserRequestsPerMinute; }

        public int getJobRetryMaxAttempts() { return jobRetryMaxAttempts; }
        public void setJobRetryMaxAttempts(int jobRetryMaxAttempts) { this.jobRetryMaxAttempts = jobRetryMaxAttempts; }
    }

    public static class Infra {
        private String mode = "local";
        private Toggle redis = new Toggle();
        private Toggle rabbit = new Toggle();

        public String getMode() { return mode; }
        public void setMode(String mode) { this.mode = mode; }

        public Toggle getRedis() { return redis; }
        public void setRedis(Toggle redis) { this.redis = redis; }

        public Toggle getRabbit() { return rabbit; }
        public void setRabbit(Toggle rabbit) { this.rabbit = rabbit; }

        public static class Toggle {
            private boolean enabled = false;

            public boolean isEnabled() { return enabled; }
            public void setEnabled(boolean enabled) { this.enabled = enabled; }
        }
    }
}
