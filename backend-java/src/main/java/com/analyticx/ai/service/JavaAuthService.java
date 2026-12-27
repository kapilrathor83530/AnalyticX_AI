package com.analyticx.ai.service;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.analyticx.ai.domain.UserAccountEntity;
import com.analyticx.ai.domain.UserPermissionEntity;
import com.analyticx.ai.dto.AuthDtos;
import com.analyticx.ai.exception.ApiException;
import com.analyticx.ai.repository.UserAccountRepository;
import com.analyticx.ai.repository.UserPermissionRepository;
import com.analyticx.ai.security.GatewayPrincipal;
import com.analyticx.ai.security.JwtTokenService;

@Service
public class JavaAuthService {

    private final UserAccountRepository userRepo;
    private final UserPermissionRepository permissionRepo;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final AuditService auditService;

    public JavaAuthService(
        UserAccountRepository userRepo,
        UserPermissionRepository permissionRepo,
        PasswordEncoder passwordEncoder,
        JwtTokenService jwtTokenService,
        AuditService auditService
    ) {
        this.userRepo = userRepo;
        this.permissionRepo = permissionRepo;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.auditService = auditService;
    }

    @Transactional
    public AuthDtos.AuthTokenResponse register(AuthDtos.RegisterRequest req) {
        String email = req.email().trim().toLowerCase();
        if (userRepo.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "An account with this email already exists.");
        }
        UserAccountEntity user = new UserAccountEntity();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setFullName(req.fullName() != null ? req.fullName().trim() : "");
        user.setRole("ANALYST");
        user.setActive(true);
        UserAccountEntity saved = userRepo.save(user);

        List<String> defaults = List.of("DATASET_READ", "DATASET_WRITE", "JOB_RUN");
        for (String perm : defaults) {
            UserPermissionEntity pe = new UserPermissionEntity();
            pe.setUserId(saved.getId());
            pe.setPermissionCode(perm);
            permissionRepo.save(pe);
        }

        String subject = "gw:" + saved.getId();
        String token = jwtTokenService.createAccessToken(subject, saved.getEmail(), saved.getRole(), defaults, 60 * 24);
        auditService.record(subject, "USER_REGISTERED", "USER", String.valueOf(saved.getId()), 201, email);
        return new AuthDtos.AuthTokenResponse(token, "Bearer", subject, saved.getEmail(), saved.getFullName(), saved.getRole(), defaults);
    }

    public AuthDtos.AuthTokenResponse login(AuthDtos.LoginRequest req) {
        String email = req.email().trim().toLowerCase();
        UserAccountEntity user = userRepo.findByEmailIgnoreCase(email)
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password."));
        if (!user.isActive() || !passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password.");
        }
        user.setUpdatedAt(Instant.now());
        List<String> perms = permissionRepo.findByUserId(user.getId()).stream()
            .map(UserPermissionEntity::getPermissionCode).toList();
        if (perms.isEmpty()) {
            perms = List.of("DATASET_READ", "DATASET_WRITE", "JOB_RUN");
        }
        String subject = "gw:" + user.getId();
        String token = jwtTokenService.createAccessToken(subject, user.getEmail(), user.getRole(), perms, 60 * 24);
        auditService.record(subject, "USER_LOGIN", "USER", String.valueOf(user.getId()), 200, email);
        return new AuthDtos.AuthTokenResponse(token, "Bearer", subject, user.getEmail(), user.getFullName(), user.getRole(), perms);
    }

    public AuthDtos.UserProfileResponse currentProfile(GatewayPrincipal principal) {
        if (principal == null) {
            return new AuthDtos.UserProfileResponse("anonymous", "anonymous@local", "Anonymous", "ANALYST", List.of(), false);
        }
        return new AuthDtos.UserProfileResponse(
            principal.userId(),
            principal.email(),
            principal.email(),
            principal.role(),
            principal.permissions(),
            principal.authenticated()
        );
    }
}
