package com.courseagent.rag;

import java.util.List;

public record IngestSummary(
        int scannedFiles,
        int ingestedFiles,
        int skippedFiles,
        int totalChunksInserted,
        long elapsedMs,
        List<String> details
) {
}
