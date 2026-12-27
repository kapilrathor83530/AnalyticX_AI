package com.analyticx.ai.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import javax.crypto.SecretKey;

import org.springframework.stereotype.Service;
import com.analyticx.ai.config.AnalyticxProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@Service
public class JwtTokenService {

    private final SecretKey signingKey;

    public JwtTokenService(AnalyticxProperties properties) {
        byte[] raw = properties.getJwtSecret().getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32) {
            try {
                raw = MessageDigest.getInstance("SHA-256").digest(raw);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to initialize JWT signing key", ex);
            }
        }
        this.signingKey = Keys.hmacShaKeyFor(raw);
    }

    public String createAccessToken(String subject, String email, String role, List<String> permissions, long expiresMinutes) {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(subject)
            .claim("email", email)
            .claim("role", role)
            .claim("permissions", permissions)
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plus(expiresMinutes, ChronoUnit.MINUTES)))
            .signWith(signingKey)
            .compact();
    }

    public Optional<Claims> parseToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
            return Optional.of(claims);
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
