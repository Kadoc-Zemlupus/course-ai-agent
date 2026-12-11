package com.courseagent.rag;

import static org.junit.jupiter.api.Assertions.*;

import com.courseagent.domain.KnowledgeChunk;
import java.util.List;
import org.junit.jupiter.api.Test;

class HybridRagUnitTest {

    private final ChunkingService chunkingService = new ChunkingService();
    private final TextTokenizer tokenizer = new TextTokenizer();

    @Test
    void chunkPageText_respectsNaturalBoundaryAndOverlap() {
        String longText = "Bullwhip Effect describes upstream amplification of demand variability. "
                + "Information sharing and continuous replenishment help mitigate it. "
                + "Newsvendor model balances overstock and understock costs using the critical ratio. "
                + "Economic Order Quantity minimizes total annual ordering and carrying cost. "
                + "Periodic review P-system reviews inventory at fixed intervals T and orders up to MAX.";

        List<String> chunks = chunkingService.chunkPageText(longText, 160, 40);
        assertTrue(chunks.size() >= 2, "Expected multiple chunks for long text");
        for (String c : chunks) {
            assertTrue(c.length() <= 170, "Chunk exceeded bound: " + c.length());
        }
    }

    @Test
    void chunkPageText_skipsBlankOrTinyNoise() {
        assertTrue(chunkingService.chunkPageText("   1 / 29  ", 500, 80).isEmpty());
    }

    @Test
    void bm25AndVectorRetrievers_rankRelevantCourseChunkFirst() {
        KnowledgeChunk c1 = makeChunk(1L, "SYE5006", "SYE_5006_Review.pdf", 13,
                "Bullwhip Effect: Upstream amplification of small demand fluctuations; mitigated by information sharing.");
        KnowledgeChunk c2 = makeChunk(2L, "SYE5006", "SYE_5006_Review.pdf", 16,
                "Single-Order Newsvendor balances overstock vs understock costs via the Critical Ratio.");
        KnowledgeChunk c3 = makeChunk(3L, "SYE6601", "SYE6601-Lecture1.pdf", 40,
                "Singular Value Decomposition SVD decomposes matrix A = U Sigma V^T.");

        List<KnowledgeChunk> corpus = List.of(c1, c2, c3);
        Bm25Retriever bm25 = new Bm25Retriever(corpus, tokenizer);
        VectorCosineRetriever vec = new VectorCosineRetriever(corpus, tokenizer);

        List<Bm25Retriever.ScoredDoc> bm25Hits = bm25.search("Bullwhip demand amplification", "SYE5006", 3);
        assertFalse(bm25Hits.isEmpty());
        assertEquals(1L, bm25Hits.get(0).chunk().getId());

        // Course isolation check: querying SYE6601 must not return SYE5006 chunks
        List<Bm25Retriever.ScoredDoc> isolatedHits = bm25.search("Bullwhip", "SYE6601", 3);
        assertTrue(isolatedHits.isEmpty());

        // Morphological / subword check via VectorCosineRetriever
        List<Bm25Retriever.ScoredDoc> vecHits = vec.search("singular value decompose matrix", "SYE6601", 3);
        assertFalse(vecHits.isEmpty());
        assertEquals(3L, vecHits.get(0).chunk().getId());
    }

    private KnowledgeChunk makeChunk(Long id, String course, String file, int page, String content) {
        KnowledgeChunk c = new KnowledgeChunk();
        c.setId(id);
        c.setDocId(id);
        c.setCourseCode(course);
        c.setFileName(file);
        c.setPageNo(page);
        c.setChunkIndex(0);
        c.setContent(content);
        return c;
    }
}
