package com.analyticx.ai.repository;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.DatasetRegistryEntity;

public interface DatasetRegistryRepository extends JpaRepository<DatasetRegistryEntity, Long> {
    Optional<DatasetRegistryEntity> findByPythonDatasetId(Long pythonDatasetId);
    Optional<DatasetRegistryEntity> findByIdAndOwnerUserId(Long id, String ownerUserId);
    Optional<DatasetRegistryEntity> findByPythonDatasetIdAndOwnerUserId(Long pythonDatasetId, String ownerUserId);
    Page<DatasetRegistryEntity> findByOwnerUserIdOrderByUpdatedAtDesc(String ownerUserId, Pageable pageable);
}
