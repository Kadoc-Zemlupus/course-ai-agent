package com.courseagent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * Defensive JSON extractor for LLM outputs: strips Markdown code fences and surrounding prose
 * before parsing with Jackson.
 */
@Component
public class JsonRepairParser {

    private final ObjectMapper objectMapper;

    public JsonRepairParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public JsonNode parseObject(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("Empty LLM JSON response");
        }
        String cleaned = stripCodeFences(rawText.trim());
        int firstBrace = cleaned.indexOf('{');
        int lastBrace = cleaned.lastIndexOf('}');
        if (firstBrace < 0 || lastBrace <= firstBrace) {
            throw new IllegalArgumentException("No JSON object boundaries found in LLM output");
        }
        String jsonSlice = cleaned.substring(firstBrace, lastBrace + 1);
        try {
            JsonNode node = objectMapper.readTree(jsonSlice);
            if (!node.isObject()) {
                throw new IllegalArgumentException("Parsed JSON root is not an object");
            }
            return node;
        } catch (Exception e) {
            throw new IllegalArgumentException("Malformed JSON from LLM: " + e.getMessage(), e);
        }
    }

    private String stripCodeFences(String text) {
        String s = text;
        if (s.startsWith("```")) {
            int firstNewline = s.indexOf('\n');
            if (firstNewline > 0) {
                s = s.substring(firstNewline + 1);
            }
        }
        if (s.endsWith("```")) {
            s = s.substring(0, s.length() - 3);
        }
        return s.trim();
    }
}
