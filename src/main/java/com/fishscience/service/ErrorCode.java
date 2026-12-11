package com.fishscience.service;

/** 可供下一阶段 Socket 响应稳定映射的业务错误码。 */
public enum ErrorCode {
    UNAUTHENTICATED, AUTHENTICATION_FAILED, FORBIDDEN, INVALID_ARGUMENT,
    NOT_FOUND, DUPLICATE_ID, CONFLICT, STORAGE_FAILURE
}