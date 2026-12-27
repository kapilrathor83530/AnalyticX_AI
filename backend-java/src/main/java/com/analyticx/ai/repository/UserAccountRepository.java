package com.analyticx.ai.repository;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import com.analyticx.ai.domain.UserAccountEntity;

public interface UserAccountRepository extends JpaRepository<UserAccountEntity, Long> {
    Optional<UserAccountEntity> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
}
