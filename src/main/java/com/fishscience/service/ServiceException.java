package com.fishscience.service;

import java.io.IOException;

public final class ServiceException extends IOException {
    private static final long serialVersionUID = 1L;
    private final ErrorCode code;

    public ServiceException(ErrorCode code, String message) {
        super(message);
        this.code = java.util.Objects.requireNonNull(code, "code");
    }

    public ServiceException(ErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = java.util.Objects.requireNonNull(code, "code");
    }

    public ErrorCode code() {
        return code;
    }
}