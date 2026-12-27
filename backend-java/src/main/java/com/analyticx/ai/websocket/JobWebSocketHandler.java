package com.analyticx.ai.websocket;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class JobWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(JobWebSocketHandler.class);

    private final ConcurrentHashMap<String, Set<WebSocketSession>> sessionsByJobId = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String jobId = extractJobId(session);
        if (jobId != null) {
            sessionsByJobId.computeIfAbsent(jobId, k -> new CopyOnWriteArraySet<>()).add(session);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String jobId = extractJobId(session);
        if (jobId != null) {
            Set<WebSocketSession> set = sessionsByJobId.get(jobId);
            if (set != null) {
                set.remove(session);
                if (set.isEmpty()) {
                    sessionsByJobId.remove(jobId);
                }
            }
        }
    }

    public void broadcast(String jobId, String jsonPayload) {
        Set<WebSocketSession> sessions = sessionsByJobId.get(jobId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        for (WebSocketSession session : sessions) {
            if (!session.isOpen()) {
                sessions.remove(session);
                continue;
            }
            try {
                session.sendMessage(new TextMessage(jsonPayload));
            } catch (Exception ex) {
                log.debug("WebSocket send failed for jobId={}: {}", jobId, ex.getMessage());
                sessions.remove(session);
            }
        }
    }

    private String extractJobId(WebSocketSession session) {
        if (session.getUri() == null) {
            return null;
        }
        String path = session.getUri().getPath();
        int idx = path.lastIndexOf('/');
        if (idx < 0 || idx >= path.length() - 1) {
            return null;
        }
        return path.substring(idx + 1);
    }
}
