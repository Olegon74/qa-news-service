package com.example.qanewsservice.exception;

import org.springframework.http.HttpStatus;

public class FileValidationException extends RuntimeException {

    private final HttpStatus status;

    public FileValidationException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
