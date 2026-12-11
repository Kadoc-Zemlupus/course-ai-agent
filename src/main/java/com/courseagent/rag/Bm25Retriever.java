package com.courseagent.rag;

import com.courseagent.domain.KnowledgeChunk;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java Okapi BM25 lexical retriever (k1=1.5, b=0.75).
 * Immutable after construction for lock-free concurrent reads.
 */
public class Bm25Retriever {

    private static final double K1 = 1.5;
    private static final double B = 0.75;

    private final TextTokenizer tokenizer;
    private final List<IndexedDoc> docs;
    private final Map<String, Double> idfMap;
    private final double avgDocLength;

    public Bm25Retriever(List<KnowledgeChunk> chunks, TextTokenizer tokenizer) {
        this.tokenizer = tokenizer;
        this.docs = new ArrayList<>(chunks.size());
        Map<String, Integer> docFreq = new HashMap<>();
        long totalLen = 0;

        for (KnowledgeChunk chunk : chunks) {
            // Boost slide filename tokens slightly by including filename without extension
            String textForIndex = chunk.getFileName().replace('_', ' ').replace(".pdf", "") + " " + chunk.getContent();
            List<String> tokens = tokenizer.tokenizeWords(textForIndex);
            Map<String, Integer> tf = new HashMap<>();
            for (String token : tokens) {
                tf.merge(token, 1, Integer::sum);
            }
            for (String uniqueToken : tf.keySet()) {
                docFreq.merge(uniqueToken, 1, Integer::sum);
            }
            totalLen += tokens.size();
            this.docs.add(new IndexedDoc(chunk, tf, tokens.size()));
        }

        int n = Math.max(1, chunks.size());
        this.avgDocLength = chunks.isEmpty() ? 1.0 : (double) totalLen / n;
        this.idfMap = new HashMap<>(docFreq.size());
        for (Map.Entry<String, Integer> entry : docFreq.entrySet()) {
            int df = entry.getValue();
            double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
            this.idfMap.put(entry.getKey(), idf);
        }
    }

    public List<ScoredDoc> search(String query, String courseCode, int limit) {
        List<String> queryTokens = tokenizer.tokenizeWords(query);
        if (queryTokens.isEmpty() || docs.isEmpty()) {
            return List.of();
        }
        Set<String> uniqueQueryTerms = new HashSet<>(queryTokens);
        boolean filterCourse = courseCode != null && !courseCode.isBlank() && !"ALL".equalsIgnoreCase(courseCode);

        List<ScoredDoc> results = new ArrayList<>();
        for (IndexedDoc doc : docs) {
            if (filterCourse && !courseCode.equalsIgnoreCase(doc.chunk().getCourseCode())) {
                continue;
            }
            double score = 0.0;
            for (String term : uniqueQueryTerms) {
                Integer tf = doc.tf().get(term);
                if (tf == null || tf == 0) {
                    continue;
                }
                double idf = idfMap.getOrDefault(term, 0.0);
                double denom = tf + K1 * (1.0 - B + B * (doc.length() / avgDocLength));
                score += idf * (tf * (K1 + 1.0)) / denom;
            }
            if (score > 0.0) {
                results.add(new ScoredDoc(doc.chunk(), score));
            }
        }

        results.sort(Comparator.comparingDouble(ScoredDoc::score).reversed());
        return results.size() > limit ? results.subList(0, limit) : results;
    }

    public record IndexedDoc(KnowledgeChunk chunk, Map<String, Integer> tf, int length) {}

    public record ScoredDoc(KnowledgeChunk chunk, double score) {}
}
