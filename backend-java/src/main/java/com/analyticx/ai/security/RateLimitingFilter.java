package com.analyticx.ai.security;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.analyticx.ai.dto.ApiErrorResponse;
import com.analyticx.ai.infra.RateLimiterService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    private final RateLimiterService rateLimiterService;
    private final ObjectMapper objectMapper;

    public RateLimitingFilter(RateLimiterService rateLimiterService, ObjectMapper objectMapper) {
        this.rateLimiterService = rateLimiterService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/actuator/") || path.startsWith("/ws/") || path.contains("/jobs/") && path.endsWith("/events");
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String actorKey;
        if (auth != null && auth.getPrincipal() instanceof GatewayPrincipal gp && !"anonymous".equals(gp.userId())) {
            actorKey = "user:" + gp.userId();
        } else {
            actorKey = "ip:" + request.getRemoteAddr();
        }

        if (!rateLimiterService.tryAcquire(actorKey)) {
            response.setStatus(429);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            ApiErrorResponse err = new ApiErrorResponse(
                Instant.now(),
                429,
                "RATE_LIMIT_EXCEEDED",
                "Too many requests. Please slow down and try again shortly.",
                request.getRequestURI(),
                Map.of()
            );
            objectMapper.writeValue(response.getWriter(), err);
            return;
        }
        filterChain.doFilter(request, response);
    }
}
