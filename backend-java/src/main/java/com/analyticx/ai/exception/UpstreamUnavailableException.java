package com.analyticx.ai.exception;

import org.springframework.http.HttpStatus;

public class UpstreamUnavailableException extends ApiException {
    public UpstreamUnavailableException(String serviceName, String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNAVAILABLE_" + serviceName.toUpperCase(), message);
    }
}
