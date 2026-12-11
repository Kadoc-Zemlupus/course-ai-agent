package com.courseagent.domain.dto;

public record ApiErrorResponse(
        String traceId,
        String errorCode,
        String message
) {
}
