package com.analyticx.ai.domain;

import java.time.Instant;
import jakarta.persistence.*;

@Entity
@Table(name = "ai_conversations")
public class AiConversationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_user_id", nullable = false, length = 128)
    private String ownerUserId = "anonymous";

    @Column(name = "dataset_id", nullable = false)
    private Long datasetId;

    @Column(name = "question", nullable = false, columnDefinition = "TEXT")
    private String question;

    @Column(name = "answer", nullable = false, columnDefinition = "TEXT")
    private String answer;

    @Column(name = "tools_used", length = 512)
    private String toolsUsed;

    @Column(name = "model_used", length = 128)
    private String modelUsed;

    @Column(name = "cached_response", nullable = false)
    private boolean cachedResponse = false;

    @Column(name = "latency_ms")
    private long latencyMs = 0L;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getOwnerUserId() { return ownerUserId; }
    public void setOwnerUserId(String ownerUserId) { this.ownerUserId = ownerUserId; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public String getToolsUsed() { return toolsUsed; }
    public void setToolsUsed(String toolsUsed) { this.toolsUsed = toolsUsed; }
    public String getModelUsed() { return modelUsed; }
    public void setModelUsed(String modelUsed) { this.modelUsed = modelUsed; }
    public boolean isCachedResponse() { return cachedResponse; }
    public void setCachedResponse(boolean cachedResponse) { this.cachedResponse = cachedResponse; }
    public long getLatencyMs() { return latencyMs; }
    public void setLatencyMs(long latencyMs) { this.latencyMs = latencyMs; }
    public Instant getCreatedAt() { return createdAt; }
}
