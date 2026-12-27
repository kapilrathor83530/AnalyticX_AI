package com.analyticx.ai.exception;

import org.springframework.http.HttpStatus;

public class CapacityExceededException extends ApiException {
    public CapacityExceededException(String message) {
        super(HttpStatus.TOO_MANY_REQUESTS, "CAPACITY_LIMITED", message);
    }
}
