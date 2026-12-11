package com.courseagent.domain.dto;

public record CitationDto(
        String fileName,
        int pageNo,
        String snippet
) {
}
