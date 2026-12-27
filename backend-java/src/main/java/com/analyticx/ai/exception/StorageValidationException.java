package com.analyticx.ai.exception;

import org.springframework.http.HttpStatus;

public class StorageValidationException extends ApiException {
    public StorageValidationException(String message) {
        super(HttpStatus.BAD_REQUEST, "INVALID_FILE_UPLOAD", message);
    }
}
