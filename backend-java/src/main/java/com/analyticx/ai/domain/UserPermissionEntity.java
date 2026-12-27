package com.analyticx.ai.domain;

import java.time.Instant;
import jakarta.persistence.*;

@Entity
@Table(name = "user_permissions")
public class UserPermissionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "permission_code", nullable = false, length = 128)
    private String permissionCode;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt = Instant.now();

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getPermissionCode() { return permissionCode; }
    public void setPermissionCode(String permissionCode) { this.permissionCode = permissionCode; }
    public Instant getGrantedAt() { return grantedAt; }
}
