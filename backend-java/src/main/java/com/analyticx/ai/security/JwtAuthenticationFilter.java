package com.analyticx.ai.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.analyticx.ai.config.AnalyticxProperties;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenService jwtTokenService;
    private final AnalyticxProperties properties;

    public JwtAuthenticationFilter(JwtTokenService jwtTokenService, AnalyticxProperties properties) {
        this.jwtTokenService = jwtTokenService;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            String token = extractBearerOrCookieToken(request);
            Optional<Claims> parsed = jwtTokenService.parseToken(token);
            if (parsed.isPresent()) {
                Claims claims = parsed.get();
                String sub = claims.getSubject();
                String email = claims.get("email", String.class);
                String role = claims.get("role", String.class);
                String effectiveRole = (role == null || role.isBlank()) ? "ANALYST" : role;

                @SuppressWarnings("unchecked")
                List<String> perms = claims.get("permissions", List.class);
                List<String> effectivePerms = perms != null ? perms : List.of("DATASET_READ", "DATASET_WRITE", "JOB_RUN");

                List<GrantedAuthority> authorities = new ArrayList<>();
                authorities.add(new SimpleGrantedAuthority("ROLE_" + effectiveRole.toUpperCase()));
                for (String p : effectivePerms) {
                    authorities.add(new SimpleGrantedAuthority("PERM_" + p));
                }

                GatewayPrincipal principal = new GatewayPrincipal(sub, email, effectiveRole, effectivePerms, true);
                UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(auth);
            } else if (!properties.isRequireAuth()) {
                String devUser = sanitizeHeaderUser(request.getHeader("X-User-Id"));
                GatewayPrincipal devPrincipal = new GatewayPrincipal(
                    devUser,
                    devUser + "@local",
                    "ANALYST",
                    List.of("DATASET_READ", "DATASET_WRITE", "JOB_RUN"),
                    true
                );
                UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    devPrincipal,
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_ANALYST"))
                );
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String sanitizeHeaderUser(String raw) {
        if (raw == null || raw.isBlank()) {
            return "anonymous";
        }
        String clean = raw.trim().replaceAll("[^a-zA-Z0-9._@-]", "");
        return clean.isBlank() ? "anonymous" : clean;
    }

    private String extractBearerOrCookieToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ") && header.length() > 7) {
            return header.substring(7).trim();
        }
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if ("analyticx_token".equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return cookie.getValue().trim();
                }
            }
        }
        return null;
    }
}
