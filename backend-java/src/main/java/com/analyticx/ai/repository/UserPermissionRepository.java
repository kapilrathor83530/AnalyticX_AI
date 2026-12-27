package com.analyticx.ai.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.UserPermissionEntity;

public interface UserPermissionRepository extends JpaRepository<UserPermissionEntity, Long> {
    List<UserPermissionEntity> findByUserId(Long userId);
}
