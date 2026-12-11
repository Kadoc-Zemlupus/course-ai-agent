package com.courseagent.service.cache;

import com.courseagent.domain.dto.CitationDto;
import java.util.List;

public record CachedQaEntry(
        String response,
        List<CitationDto> citations
) {
}
