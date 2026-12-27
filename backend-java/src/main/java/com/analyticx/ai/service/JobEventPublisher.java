package com.analyticx.ai.service;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.analyticx.ai.dto.JobEventPayload;
import com.analyticx.ai.websocket.JobWebSocketHandler;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class JobEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(JobEventPublisher.class);

    private final ConcurrentHashMap<String, List<SseEmitter>> sseEmitters = new ConcurrentHashMap<>();
    private final JobWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;

    public JobEventPublisher(JobWebSocketHandler webSocketHandler, ObjectMapper objectMapper) {
        this.webSocketHandler = webSocketHandler;
        this.objectMapper = objectMapper;
    }

    public SseEmitter registerSse(String jobId, JobEventPayload initialSnapshot) {
        SseEmitter emitter = new SseEmitter(0L);
        sseEmitters.computeIfAbsent(jobId, k -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> removeEmitter(jobId, emitter));
        emitter.onTimeout(() -> removeEmitter(jobId, emitter));
        emitter.onError(e -> removeEmitter(jobId, emitter));

        try {
            emitter.send(SseEmitter.event().name("job_update").data(initialSnapshot));
            if (initialSnapshot.state().isTerminal()) {
                emitter.complete();
            }
        } catch (Exception ex) {
            removeEmitter(jobId, emitter);
        }
        return emitter;
    }

    public void publish(JobEventPayload payload) {
        try {
            webSocketHandler.broadcast(payload.jobId(), objectMapper.writeValueAsString(payload));
        } catch (Exception ex) {
            log.debug("Failed serializing WS job event {}: {}", payload.jobId(), ex.getMessage());
        }

        List<SseEmitter> list = sseEmitters.get(payload.jobId());
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("job_update").data(payload));
                if (payload.state().isTerminal()) {
                    emitter.complete();
                    list.remove(emitter);
                }
            } catch (Exception ex) {
                list.remove(emitter);
            }
        }
        if (list.isEmpty()) {
            sseEmitters.remove(payload.jobId());
        }
    }

    private void removeEmitter(String jobId, SseEmitter emitter) {
        List<SseEmitter> list = sseEmitters.get(jobId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                sseEmitters.remove(jobId);
            }
        }
    }
}
