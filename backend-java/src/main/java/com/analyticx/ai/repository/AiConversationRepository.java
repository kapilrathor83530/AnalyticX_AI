package com.analyticx.ai.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.AiConversationEntity;

public interface AiConversationRepository extends JpaRepository<AiConversationEntity, Long> {
    Page<AiConversationEntity> findByOwnerUserIdAndDatasetIdOrderByCreatedAtDesc(
        String ownerUserId, Long datasetId, Pageable pageable);
}
