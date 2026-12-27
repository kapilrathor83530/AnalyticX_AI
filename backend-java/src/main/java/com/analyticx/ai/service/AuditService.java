package com.analyticx.ai.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.analyticx.ai.domain.AuditLogEntity;
import com.analyticx.ai.repository.AuditLogRepository;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public void record(String actorUserId, String action, String resourceType, String resourceId, int httpStatus, String details) {
        try {
            AuditLogEntity entry = new AuditLogEntity();
            entry.setActorUserId(actorUserId == null || actorUserId.isBlank() ? "anonymous" : actorUserId);
            entry.setAction(action);
            entry.setResourceType(resourceType);
            entry.setResourceId(resourceId);
            entry.setHttpStatus(httpStatus);
            entry.setDetails(details);
            auditLogRepository.save(entry);
        } catch (Exception ex) {
            log.warn("Audit persistence skipped for action={}: {}", action, ex.getMessage());
        }
    }
}
