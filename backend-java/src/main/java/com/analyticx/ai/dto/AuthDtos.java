package com.analyticx.ai.dto;

import java.util.List;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
        @NotBlank @Email String email,
        @NotBlank @Size(min = 6, max = 128) String password,
        @Size(max = 120) String fullName
    ) {}

    public record LoginRequest(
        @NotBlank @Email String email,
        @NotBlank String password
    ) {}

    public record AuthTokenResponse(
        String accessToken,
        String tokenType,
        String userId,
        String email,
        String fullName,
        String role,
        List<String> permissions
    ) {}

    public record UserProfileResponse(
        String userId,
        String email,
        String fullName,
        String role,
        List<String> permissions,
        boolean authenticated
    ) {}
}
