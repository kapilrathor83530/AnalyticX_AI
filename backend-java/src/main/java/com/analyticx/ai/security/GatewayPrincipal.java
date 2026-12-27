package com.analyticx.ai.security;

import java.util.List;

public record GatewayPrincipal(
    String userId,
    String email,
    String role,
    List<String> permissions,
    boolean authenticated
) {
    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
