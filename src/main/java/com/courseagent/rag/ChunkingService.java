package com.courseagent.rag;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Page-aware sliding-window text chunker.
 * Preserves slide/page boundaries for exact citation ([fileName · Pxx]) while avoiding mid-word splits.
 */
@Component
public class ChunkingService {

    public List<String> chunkPageText(String rawText, int chunkSize, int chunkOverlap) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }
        String normalized = normalizeWhitespace(rawText);
        if (normalized.length() < 20) {
            return List.of();
        }
        if (normalized.length() <= chunkSize) {
            return List.of(normalized);
        }

        int safeOverlap = Math.max(0, Math.min(chunkOverlap, chunkSize / 3));
        List<String> chunks = new ArrayList<>();
        int start = 0;
        int len = normalized.length();

        while (start < len) {
            int targetEnd = Math.min(start + chunkSize, len);
            int end = targetEnd;

            if (targetEnd < len) {
                int boundary = findNaturalBoundary(normalized, start + chunkSize / 2, targetEnd);
                if (boundary > start) {
                    end = boundary;
                }
            }

            if (end < len && Character.isHighSurrogate(normalized.charAt(end - 1))) {
                end = Math.min(len, end + 1);
            }
            String piece = stripLoneSurrogates(normalized.substring(start, end)).trim();
            if (piece.length() >= 20) {
                chunks.add(piece);
            }
            if (end >= len) {
                break;
            }
            int nextStart = end - safeOverlap;
            if (nextStart <= start) {
                nextStart = end;
            }
            if (nextStart < len && Character.isLowSurrogate(normalized.charAt(nextStart))) {
                nextStart++;
            }
            start = nextStart;
        }
        return chunks;
    }

    private String normalizeWhitespace(String raw) {
        return stripLoneSurrogates(raw).replace("\r\n", "\n")
                .replace('\r', '\n')
                .replaceAll("[ \\t\\x0B\\f]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private String stripLoneSurrogates(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                    sb.append(c).append(s.charAt(i + 1));
                    i++;
                }
            } else if (!Character.isLowSurrogate(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private int findNaturalBoundary(String text, int minPos, int maxPos) {
        for (int i = maxPos; i > minPos; i--) {
            char c = text.charAt(i - 1);
            if (c == '\n' || c == '.' || c == '!' || c == '?' || c == '。' || c == '；' || c == ';') {
                return i;
            }
        }
        for (int i = maxPos; i > minPos; i--) {
            if (Character.isWhitespace(text.charAt(i - 1))) {
                return i;
            }
        }
        return maxPos;
    }
}
