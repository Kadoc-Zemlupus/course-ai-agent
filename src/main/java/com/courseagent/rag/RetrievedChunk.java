package com.courseagent.rag;

import com.courseagent.domain.KnowledgeChunk;

public record RetrievedChunk(
        KnowledgeChunk chunk,
        double rrfScore,
        double bm25Score,
        double vectorScore,
        int bm25Rank,
        int vectorRank
) {
    public String citationLabel() {
        return chunk.getFileName() + " · P" + chunk.getPageNo();
    }
}
