package com.courseagent.controller;

import com.courseagent.domain.CourseDocument;
import com.courseagent.mapper.CourseDocumentMapper;
import com.courseagent.mapper.KnowledgeChunkMapper;
import com.courseagent.rag.HybridRagService;
import com.courseagent.rag.IngestSummary;
import com.courseagent.rag.PdfIngestService;
import com.courseagent.rag.RetrievedChunk;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/kb")
public class KbController {

    private final PdfIngestService pdfIngestService;
    private final HybridRagService hybridRagService;
    private final CourseDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;

    public KbController(PdfIngestService pdfIngestService,
                        HybridRagService hybridRagService,
                        CourseDocumentMapper documentMapper,
                        KnowledgeChunkMapper chunkMapper) {
        this.pdfIngestService = pdfIngestService;
        this.hybridRagService = hybridRagService;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
    }

    @PostMapping("/ingest")
    public IngestSummary ingest(
            @RequestParam(defaultValue = "ALL") String courseCode,
            @RequestParam(defaultValue = "false") boolean force) {
        return pdfIngestService.ingestDirectory(courseCode, force);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        List<CourseDocument> docs = documentMapper.findAll();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("totalDocuments", docs.size());
        res.put("totalChunksInDb", chunkMapper.countAll());
        res.put("indexedChunksInMemory", hybridRagService.getIndexedChunkCount());
        res.put("sye5006Chunks", chunkMapper.countByCourseCode("SYE5006"));
        res.put("sye6601Chunks", chunkMapper.countByCourseCode("SYE6601"));
        res.put("documents", docs);
        return res;
    }

    @GetMapping("/search")
    public Map<String, Object> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "ALL") String courseCode,
            @RequestParam(defaultValue = "5") int topK) {
        long start = System.currentTimeMillis();
        List<RetrievedChunk> hits = hybridRagService.search(query, courseCode, topK);
        long elapsed = System.currentTimeMillis() - start;

        List<Map<String, Object>> formatted = hits.stream().map(h -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("citation", h.citationLabel());
            m.put("courseCode", h.chunk().getCourseCode());
            m.put("rrfScore", h.rrfScore());
            m.put("bm25Score", h.bm25Score());
            m.put("bm25Rank", h.bm25Rank());
            m.put("vectorScore", h.vectorScore());
            m.put("vectorRank", h.vectorRank());
            m.put("content", h.chunk().getContent());
            return m;
        }).toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("query", query);
        res.put("courseCode", courseCode);
        res.put("latencyMs", elapsed);
        res.put("hitCount", formatted.size());
        res.put("hits", formatted);
        return res;
    }
}
