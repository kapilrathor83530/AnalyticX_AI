package com.analyticx.ai.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.analyticx.ai.client.PythonAnalyticsClient;
import com.analyticx.ai.domain.DatasetRegistryEntity;
import com.analyticx.ai.exception.ResourceNotFoundException;
import com.analyticx.ai.infra.CacheProvider;
import com.analyticx.ai.infra.CoordinationLockService;
import com.analyticx.ai.repository.DatasetRegistryRepository;
import com.analyticx.ai.security.GatewayPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class DatasetOrchestrationService {

    private final DatasetRegistryRepository datasetRegistryRepository;
    private final StorageSecurityService storageSecurityService;
    private final PythonAnalyticsClient pythonClient;
    private final CacheProvider cacheProvider;
    private final CoordinationLockService lockService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public DatasetOrchestrationService(
        DatasetRegistryRepository datasetRegistryRepository,
        StorageSecurityService storageSecurityService,
        PythonAnalyticsClient pythonClient,
        CacheProvider cacheProvider,
        CoordinationLockService lockService,
        AuditService auditService,
        ObjectMapper objectMapper
    ) {
        this.datasetRegistryRepository = datasetRegistryRepository;
        this.storageSecurityService = storageSecurityService;
        this.pythonClient = pythonClient;
        this.cacheProvider = cacheProvider;
        this.lockService = lockService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> uploadDataset(MultipartFile file, Long workspaceId, GatewayPrincipal principal) {
        String ownerId = principal != null ? principal.userId() : "anonymous";
        StorageSecurityService.StoredUpload stored = storageSecurityService.validateAndStoreUpload(file, ownerId);

        Map<String, Object> pyDataset;
        try {
            pyDataset = pythonClient.uploadDatasetFromFile(stored.path(), stored.sanitizedFilename(), workspaceId);
        } catch (RuntimeException ex) {
            storageSecurityService.deleteQuietly(stored.path());
            throw ex;
        }

        Number pyIdNum = (Number) pyDataset.get("id");
        Long pyDatasetId = pyIdNum != null ? pyIdNum.longValue() : null;

        DatasetRegistryEntity entity = new DatasetRegistryEntity();
        entity.setPythonDatasetId(pyDatasetId);
        entity.setOwnerUserId(ownerId);
        entity.setDatasetName(String.valueOf(pyDataset.getOrDefault("name", stored.sanitizedFilename())));
        entity.setOriginalFilename(stored.sanitizedFilename());
        entity.setStoredPath(stored.path().toString());
        entity.setSizeBytes(stored.sizeBytes());
        entity.setVersion(((Number) pyDataset.getOrDefault("version", 1)).intValue());
        entity.setSchemaFingerprint(stored.sha256());
        try {
            entity.setMetadataJson(objectMapper.writeValueAsString(pyDataset.getOrDefault("dataset_metadata", Map.of())));
        } catch (Exception ignore) {}

        DatasetRegistryEntity saved = datasetRegistryRepository.save(entity);
        auditService.record(ownerId, "DATASET_UPLOADED", "DATASET",
            String.valueOf(pyDatasetId != null ? pyDatasetId : saved.getId()), 200, stored.sanitizedFilename());

        return pyDataset;
    }

    public DatasetRegistryEntity assertDatasetAccess(Long datasetId, GatewayPrincipal principal) {
        var found = datasetRegistryRepository.findByPythonDatasetId(datasetId)
            .or(() -> datasetRegistryRepository.findById(datasetId));
        if (found.isEmpty()) {
            // Backfill lookup allowed when anonymous or pre-seeded sample datasets exist in Python.
            if (principal == null || "anonymous".equals(principal.userId())) {
                DatasetRegistryEntity synthetic = new DatasetRegistryEntity();
                synthetic.setPythonDatasetId(datasetId);
                synthetic.setOwnerUserId("anonymous");
                synthetic.setDatasetName("Dataset #" + datasetId);
                synthetic.setOriginalFilename("dataset_" + datasetId);
                synthetic.setStoredPath("managed-by-python");
                synthetic.setSizeBytes(0L);
                return synthetic;
            }
            throw new ResourceNotFoundException("Dataset #" + datasetId + " not found in gateway registry.");
        }

        DatasetRegistryEntity ds = found.get();
        if (principal != null && !principal.isAdmin()
            && !"anonymous".equals(ds.getOwnerUserId())
            && !ds.getOwnerUserId().equals(principal.userId())) {
            throw new AccessDeniedException("User does not own dataset #" + datasetId);
        }
        return ds;
    }

    @Transactional
    public void bumpDatasetVersionAndInvalidateCaches(Long datasetId) {
        datasetRegistryRepository.findByPythonDatasetId(datasetId).ifPresent(ds -> {
            ds.setVersion(ds.getVersion() + 1);
            ds.setUpdatedAt(Instant.now());
            datasetRegistryRepository.save(ds);
        });
        cacheProvider.evictByPrefix("ds:" + datasetId + ":");
    }

    public Map<String, Object> autoCleanWithLock(Long datasetId, boolean saveAsNewVersion, GatewayPrincipal principal) {
        assertDatasetAccess(datasetId, principal);
        return lockService.withLock("clean:" + datasetId, Duration.ofSeconds(10), () -> {
            Map<String, Object> res = pythonClient.autoClean(datasetId, saveAsNewVersion);
            bumpDatasetVersionAndInvalidateCaches(datasetId);
            auditService.record(principal != null ? principal.userId() : "anonymous",
                "DATASET_CLEANED", "DATASET", String.valueOf(datasetId), 200, "saveAsNewVersion=" + saveAsNewVersion);
            return res;
        });
    }
}
