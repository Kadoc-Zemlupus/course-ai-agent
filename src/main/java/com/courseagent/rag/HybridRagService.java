package com.courseagent.rag;

import com.courseagent.config.AppProperties;
import com.courseagent.domain.KnowledgeChunk;
import com.courseagent.mapper.KnowledgeChunkMapper;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Dual-channel Hybrid RAG Retriever (BM25 + Subword/Word Vector Cosine) fused via Reciprocal Rank Fusion (RRF).
 * Uses an immutable volatile snapshot so index rebuilds never block concurrent read queries.
 */
@Service
public class HybridRagService {

    private static final Logger log = LoggerFactory.getLogger(HybridRagService.class);

    private final KnowledgeChunkMapper chunkMapper;
    private final TextTokenizer tokenizer;
    private final AppProperties appProperties;

    private volatile IndexSnapshot snapshot = new IndexSnapshot(
            new Bm25Retriever(List.of(), new TextTokenizer()),
            new VectorCosineRetriever(List.of(), new TextTokenizer()),
            0
    );

    public HybridRagService(KnowledgeChunkMapper chunkMapper,
                            TextTokenizer tokenizer,
                            AppProperties appProperties) {
        this.chunkMapper = chunkMapper;
        this.tokenizer = tokenizer;
        this.appProperties = appProperties;
    }

    @PostConstruct
    public void init() {
        rebuildIndex();
    }

    public void rebuildIndex() {
        List<KnowledgeChunk> allChunks = chunkMapper.findAll();
        Bm25Retriever bm25 = new Bm25Retriever(allChunks, tokenizer);
        VectorCosineRetriever vector = new VectorCosineRetriever(allChunks, tokenizer);
        this.snapshot = new IndexSnapshot(bm25, vector, allChunks.size());
        log.info("Hybrid RAG index built cleanly with {} chunks.", allChunks.size());
    }

    public int getIndexedChunkCount() {
        return snapshot.totalChunks();
    }

    public List<RetrievedChunk> search(String query, String courseCode, Integer customTopK) {
        IndexSnapshot current = this.snapshot;
        if (current.totalChunks() == 0 || query == null || query.isBlank()) {
            return List.of();
        }
        int topK = (customTopK != null && customTopK > 0) ? customTopK : appProperties.getRag().getTopK();
        int candidateLimit = Math.max(topK * 4, 20);
        int rrfK = appProperties.getRag().getRrfK();

        List<Bm25Retriever.ScoredDoc> bm25List = current.bm25().search(query, courseCode, candidateLimit);
        List<Bm25Retriever.ScoredDoc> vecList = current.vector().search(query, courseCode, candidateLimit);

        Map<Long, FusionAccumulator> fused = new HashMap<>();

        for (int i = 0; i < bm25List.size(); i++) {
            Bm25Retriever.ScoredDoc item = bm25List.get(i);
            int rank = i + 1;
            FusionAccumulator acc = fused.computeIfAbsent(item.chunk().getId(), id -> new FusionAccumulator(item.chunk()));
            acc.bm25Rank = rank;
            acc.bm25Score = item.score();
            acc.rrfScore += 1.0 / (rrfK + rank);
        }

        for (int i = 0; i < vecList.size(); i++) {
            Bm25Retriever.ScoredDoc item = vecList.get(i);
            int rank = i + 1;
            FusionAccumulator acc = fused.computeIfAbsent(item.chunk().getId(), id -> new FusionAccumulator(item.chunk()));
            acc.vectorRank = rank;
            acc.vectorScore = item.score();
            acc.rrfScore += 1.0 / (rrfK + rank);
        }

        List<RetrievedChunk> ranked = new ArrayList<>(fused.size());
        for (FusionAccumulator acc : fused.values()) {
            ranked.add(new RetrievedChunk(
                    acc.chunk,
                    round4(acc.rrfScore),
                    round4(acc.bm25Score),
                    round4(acc.vectorScore),
                    acc.bm25Rank,
                    acc.vectorRank
            ));
        }

        ranked.sort(Comparator.comparingDouble(RetrievedChunk::rrfScore).reversed());
        return ranked.size() > topK ? ranked.subList(0, topK) : ranked;
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static class FusionAccumulator {
        final KnowledgeChunk chunk;
        double rrfScore = 0.0;
        double bm25Score = 0.0;
        double vectorScore = 0.0;
        int bm25Rank = -1;
        int vectorRank = -1;

        FusionAccumulator(KnowledgeChunk chunk) {
            this.chunk = chunk;
        }
    }

    private record IndexSnapshot(Bm25Retriever bm25, VectorCosineRetriever vector, int totalChunks) {}
}
