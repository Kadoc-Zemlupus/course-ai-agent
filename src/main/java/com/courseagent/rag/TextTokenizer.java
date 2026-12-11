package com.courseagent.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Bilingual tokenizer for academic slides (English + Chinese).
 * Supports exact term/acronym preservation (EOQ, MRP, S&OP, SVD, AdamW) and subword char n-grams.
 */
@Component
public class TextTokenizer {

    private static final Pattern WORD_PATTERN = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9&+\\-']*|[\\u4e00-\\u9fff]+");

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "and", "or", "but", "in", "on", "at", "to", "for", "of", "with", "by",
            "from", "as", "is", "are", "was", "were", "be", "been", "being", "it", "its", "this",
            "that", "these", "those", "we", "you", "they", "can", "will", "may", "should", "what",
            "how", "why", "which", "who", "when", "where", "about", "into", "over", "under", "between",
            "的", "了", "是", "在", "和", "与", "什么", "如何", "怎么", "请", "一下", "给我", "介绍"
    );

    public List<String> tokenizeWords(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        Matcher matcher = WORD_PATTERN.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String raw = matcher.group();
            if (isCjk(raw.charAt(0))) {
                addCjkTokens(raw, tokens);
            } else {
                String cleaned = raw.replaceAll("^['-]+|['-]+$", "");
                if (cleaned.length() >= 2 && !STOP_WORDS.contains(cleaned)) {
                    tokens.add(cleaned);
                    String stemmed = lightStem(cleaned);
                    if (!stemmed.equals(cleaned) && stemmed.length() >= 2) {
                        tokens.add(stemmed);
                    }
                }
            }
        }
        return tokens;
    }

    /**
     * Produces word tokens plus character 4-grams for semantic/morphological fuzzy matching
     * (e.g., "forecasting" <-> "forecast", "optimization" <-> "optimize").
     */
    public List<String> tokenizeWithSubwords(String text) {
        List<String> words = tokenizeWords(text);
        if (words.isEmpty()) {
            return List.of();
        }
        List<String> features = new ArrayList<>(words.size() * 2);
        for (String w : words) {
            features.add("w:" + w);
            if (!isCjk(w.charAt(0)) && w.length() >= 5) {
                for (int i = 0; i <= w.length() - 4; i++) {
                    features.add("g:" + w.substring(i, i + 4));
                }
            }
        }
        return features;
    }

    private void addCjkTokens(String run, List<String> out) {
        if (run.length() == 1) {
            if (!STOP_WORDS.contains(run)) {
                out.add(run);
            }
            return;
        }
        for (int i = 0; i < run.length() - 1; i++) {
            String bigram = run.substring(i, i + 2);
            if (!STOP_WORDS.contains(bigram)) {
                out.add(bigram);
            }
        }
    }

    private boolean isCjk(char c) {
        return c >= '\u4e00' && c <= '\u9fff';
    }

    private String lightStem(String word) {
        if (word.length() <= 4) {
            return word;
        }
        if (word.endsWith("ies") && word.length() > 5) {
            return word.substring(0, word.length() - 3) + "y";
        }
        if (word.endsWith("ing") && word.length() > 6) {
            return word.substring(0, word.length() - 3);
        }
        if (word.endsWith("tion") && word.length() > 6) {
            return word.substring(0, word.length() - 4);
        }
        if (word.endsWith("ed") && word.length() > 5) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("s") && !word.endsWith("ss") && word.length() > 4) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}
