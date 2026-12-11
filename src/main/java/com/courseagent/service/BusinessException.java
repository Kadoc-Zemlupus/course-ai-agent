package com.courseagent.service;

public class BusinessException extends RuntimeException {

    private final int httpStatus;
    private final String errorCode;
    private final String traceId;

    public BusinessException(int httpStatus, String errorCode, String message, String traceId) {
        super(message);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
        this.traceId = traceId;
    }

    public int getHttpStatus() { return httpStatus; }
    public String getErrorCode() { return errorCode; }
    public String getTraceId() { return traceId; }
}
