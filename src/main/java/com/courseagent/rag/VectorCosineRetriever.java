package com.courseagent.rag;

import com.courseagent.domain.KnowledgeChunk;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java subword + word TF-IDF L2-normalized vector cosine similarity retriever.
 * Complements BM25 by capturing morphological/subword overlap (e.g., forecast <-> forecasting)
 * without requiring an external paid embedding service.
 */
public class VectorCosineRetriever {

    private final TextTokenizer tokenizer;
    private final List<VectorDoc> docs;
    private final Map<String, Double> idfMap;

    public VectorCosineRetriever(List<KnowledgeChunk> chunks, TextTokenizer tokenizer) {
        this.tokenizer = tokenizer;
        Map<String, Integer> docFreq = new HashMap<>();
        List<Map<String, Integer>> rawTfs = new ArrayList<>(chunks.size());

        for (KnowledgeChunk chunk : chunks) {
            List<String> features = tokenizer.tokenizeWithSubwords(chunk.getContent());
            Map<String, Integer> tf = new HashMap<>();
            for (String f : features) {
                tf.merge(f, 1, Integer::sum);
            }
            for (String uniqueFeature : tf.keySet()) {
                docFreq.merge(uniqueFeature, 1, Integer::sum);
            }
            rawTfs.add(tf);
        }

        int n = Math.max(1, chunks.size());
        this.idfMap = new HashMap<>(docFreq.size());
        for (Map.Entry<String, Integer> e : docFreq.entrySet()) {
            double idf = Math.log((n + 1.0) / (e.getValue() + 1.0)) + 1.0;
            this.idfMap.put(e.getKey(), idf);
        }

        this.docs = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Map<String, Double> normalizedVec = toNormalizedVector(rawTfs.get(i));
            this.docs.add(new VectorDoc(chunks.get(i), normalizedVec));
        }
    }

    public List<Bm25Retriever.ScoredDoc> search(String query, String courseCode, int limit) {
        List<String> features = tokenizer.tokenizeWithSubwords(query);
        if (features.isEmpty() || docs.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> queryTf = new HashMap<>();
        for (String f : features) {
            queryTf.merge(f, 1, Integer::sum);
        }
        Map<String, Double> queryVec = toNormalizedVector(queryTf);
        if (queryVec.isEmpty()) {
            return List.of();
        }

        boolean filterCourse = courseCode != null && !courseCode.isBlank() && !"ALL".equalsIgnoreCase(courseCode);
        List<Bm25Retriever.ScoredDoc> results = new ArrayList<>();

        for (VectorDoc doc : docs) {
            if (filterCourse && !courseCode.equalsIgnoreCase(doc.chunk().getCourseCode())) {
                continue;
            }
            double dot = 0.0;
            for (Map.Entry<String, Double> entry : queryVec.entrySet()) {
                Double docWeight = doc.vector().get(entry.getKey());
                if (docWeight != null) {
                    dot += entry.getValue() * docWeight;
                }
            }
            if (dot > 0.0) {
                results.add(new Bm25Retriever.ScoredDoc(doc.chunk(), dot));
            }
        }

        results.sort(Comparator.comparingDouble(Bm25Retriever.ScoredDoc::score).reversed());
        return results.size() > limit ? results.subList(0, limit) : results;
    }

    private Map<String, Double> toNormalizedVector(Map<String, Integer> tf) {
        Map<String, Double> weighted = new HashMap<>(tf.size());
        double normSq = 0.0;
        for (Map.Entry<String, Integer> e : tf.entrySet()) {
            Double idf = idfMap.get(e.getKey());
            if (idf == null) {
                continue;
            }
            double w = (1.0 + Math.log(e.getValue())) * idf;
            weighted.put(e.getKey(), w);
            normSq += w * w;
        }
        if (normSq == 0.0) {
            return Map.of();
        }
        double norm = Math.sqrt(normSq);
        for (Map.Entry<String, Double> e : weighted.entrySet()) {
            e.setValue(e.getValue() / norm);
        }
        return weighted;
    }

    public record VectorDoc(KnowledgeChunk chunk, Map<String, Double> vector) {}
}
