package com.analyticx.ai.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.analyticx.ai.config.AnalyticxProperties;
import com.analyticx.ai.exception.StorageValidationException;

@Service
public class StorageSecurityService {

    private static final Logger log = LoggerFactory.getLogger(StorageSecurityService.class);
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".csv", ".xlsx", ".xls", ".json", ".parquet", ".tsv");

    private final Path baseStorageDir;
    private final long maxUploadBytes;

    public StorageSecurityService(AnalyticxProperties properties) {
        this.baseStorageDir = Paths.get(properties.getUploadStorageDir()).toAbsolutePath().normalize();
        this.maxUploadBytes = properties.getUploadMaxBytes();
        try {
            Files.createDirectories(this.baseStorageDir);
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to create gateway upload storage directory", ex);
        }
    }

    public record StoredUpload(Path path, String sanitizedFilename, long sizeBytes, String sha256) {}

    public StoredUpload validateAndStoreUpload(MultipartFile file, String ownerUserId) {
        if (file == null || file.isEmpty()) {
            throw new StorageValidationException("Uploaded file is empty.");
        }
        if (file.getSize() > maxUploadBytes) {
            throw new StorageValidationException("File exceeds maximum allowed size of " + (maxUploadBytes / (1024 * 1024)) + " MB.");
        }

        String rawName = file.getOriginalFilename();
        if (rawName == null || rawName.isBlank()) {
            throw new StorageValidationException("Original filename is missing.");
        }
        String sanitized = sanitizeFilename(rawName);
        String lower = sanitized.toLowerCase(Locale.ROOT);
        boolean extAllowed = ALLOWED_EXTENSIONS.stream().anyMatch(lower::endsWith);
        if (!extAllowed) {
            throw new StorageValidationException("Unsupported file type. Allowed extensions: CSV, XLSX, XLS, JSON, Parquet, TSV.");
        }

        String safeOwner = ownerUserId.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path userDir = baseStorageDir.resolve("user_" + safeOwner).normalize();
        if (!userDir.startsWith(baseStorageDir)) {
            throw new StorageValidationException("Invalid storage path resolved.");
        }

        String storedName = UUID.randomUUID() + "_" + sanitized;
        Path targetFile = userDir.resolve(storedName).normalize();
        if (!targetFile.startsWith(userDir)) {
            throw new StorageValidationException("Path traversal detected in filename.");
        }

        try {
            Files.createDirectories(userDir);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
            long actualSize = Files.size(targetFile);
            if (actualSize == 0) {
                Files.deleteIfExists(targetFile);
                throw new StorageValidationException("Uploaded file contains 0 bytes.");
            }
            String digest = sha256File(targetFile);
            return new StoredUpload(targetFile, sanitized, actualSize, digest);
        } catch (StorageValidationException sve) {
            throw sve;
        } catch (IOException ex) {
            try { Files.deleteIfExists(targetFile); } catch (IOException ignore) {}
            throw new StorageValidationException("Failed storing uploaded file safely.");
        }
    }

    public String sanitizeFilename(String rawName) {
        String leaf = Paths.get(rawName.replace('\\', '/')).getFileName().toString();
        String cleaned = leaf.replaceAll("[^a-zA-Z0-9._\\-() ]", "_").trim();
        if (cleaned.isEmpty() || cleaned.contains("..")) {
            throw new StorageValidationException("Invalid filename.");
        }
        return cleaned.length() > 180 ? cleaned.substring(cleaned.length() - 180) : cleaned;
    }

    public void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Path norm = path.toAbsolutePath().normalize();
            if (norm.startsWith(baseStorageDir)) {
                Files.deleteIfExists(norm);
            }
        } catch (IOException ex) {
            log.debug("Failed cleanup for temp file {}: {}", path, ex.getMessage());
        }
    }

    @Scheduled(fixedDelay = 3_600_000L)
    public void cleanupAbandonedTempFiles() {
        Path tmpDir = baseStorageDir.resolve("tmp");
        if (!Files.exists(tmpDir)) {
            return;
        }
        Instant cutoff = Instant.now().minus(6, ChronoUnit.HOURS);
        try (var stream = Files.walk(tmpDir)) {
            stream.filter(Files::isRegularFile).forEach(p -> {
                try {
                    if (Files.getLastModifiedTime(p).toInstant().isBefore(cutoff)) {
                        Files.deleteIfExists(p);
                    }
                } catch (IOException ignore) {}
            });
        } catch (IOException ex) {
            log.debug("Temp cleanup scan failed: {}", ex.getMessage());
        }
    }

    private String sha256File(Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception ex) {
            return "";
        }
    }
}
