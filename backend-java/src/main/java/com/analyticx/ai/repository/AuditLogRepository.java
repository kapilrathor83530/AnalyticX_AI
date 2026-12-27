package com.analyticx.ai.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.AuditLogEntity;

public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {
    Page<AuditLogEntity> findByActorUserIdOrderByCreatedAtDesc(String actorUserId, Pageable pageable);
}
