package com.analyticx.ai.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.analyticx.ai.dto.AuthDtos;
import com.analyticx.ai.security.GatewayPrincipal;
import com.analyticx.ai.service.JavaAuthService;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/gateway-auth")
public class JavaAuthController {

    private final JavaAuthService authService;

    public JavaAuthController(JavaAuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthDtos.AuthTokenResponse> register(@Valid @RequestBody AuthDtos.RegisterRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(req));
    }

    @PostMapping("/login")
    public AuthDtos.AuthTokenResponse login(@Valid @RequestBody AuthDtos.LoginRequest req) {
        return authService.login(req);
    }

    @GetMapping("/me")
    public AuthDtos.UserProfileResponse me(@AuthenticationPrincipal GatewayPrincipal principal) {
        return authService.currentProfile(principal);
    }
}
