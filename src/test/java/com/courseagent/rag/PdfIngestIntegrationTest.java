package com.courseagent.rag;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("dev")
class PdfIngestIntegrationTest {

    @Autowired
    private PdfIngestService pdfIngestService;

    @Autowired
    private HybridRagService hybridRagService;

    @Test
    void ingestAllRealCoursePdfsAndVerifyHybridSearch() {
        Path pptDir = Path.of("D:/projects/course-ai-agent/course-ppt");
        if (!Files.isDirectory(pptDir)) {
            return;
        }

        IngestSummary first = pdfIngestService.ingestDirectory("ALL", false);
        assertEquals(24, first.scannedFiles(), "Expected all 24 SYE5006 + SYE6601 PDFs");
        assertTrue(hybridRagService.getIndexedChunkCount() > 100,
                "Expected >100 chunks indexed, got " + hybridRagService.getIndexedChunkCount());

        // Second run must be 100% idempotent (all skipped)
        IngestSummary second = pdfIngestService.ingestDirectory("ALL", false);
        assertEquals(24, second.skippedFiles(), "Expected idempotent skip on unchanged PDFs");
        assertEquals(0, second.ingestedFiles());

        // Verify batch-insert path explicitly via force reindex of SYE5006
        IngestSummary reindexSye5006 = pdfIngestService.ingestDirectory("SYE5006", true);
        assertEquals(11, reindexSye5006.ingestedFiles());
        assertTrue(reindexSye5006.totalChunksInserted() > 100);

        // Verify real SYE5006 exam retrieval
        List<RetrievedChunk> sye5006Hits = hybridRagService.search("Bullwhip Effect demand amplification", "SYE5006", 5);
        assertFalse(sye5006Hits.isEmpty(), "Expected SYE5006 Bullwhip hits");
        assertTrue(sye5006Hits.stream().allMatch(h -> "SYE5006".equals(h.chunk().getCourseCode())));

        // Verify real SYE6601 exam retrieval
        List<RetrievedChunk> sye6601Hits = hybridRagService.search("strongly convex function gradient descent", "SYE6601", 5);
        assertFalse(sye6601Hits.isEmpty(), "Expected SYE6601 convex optimization hits");
        assertTrue(sye6601Hits.stream().allMatch(h -> "SYE6601".equals(h.chunk().getCourseCode())));
    }
}
