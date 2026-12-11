package com.courseagent.llm;

import com.courseagent.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * OpenAI-compatible DeepSeek Chat Completions client supporting both synchronous JSON calls
 * and real-time token-by-token SSE streaming via Java 17 HttpClient.
 */
@Component
public class DeepSeekClient implements LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(DeepSeekClient.class);

    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final HttpClient streamingHttpClient;
    private final String baseUrl;
    private volatile String cachedApiKey;

    public DeepSeekClient(AppProperties appProperties, ObjectMapper objectMapper) {
        this.appProperties = appProperties;
        this.objectMapper = objectMapper;
        this.baseUrl = trimTrailingSlash(appProperties.getLlm().getBaseUrl());

        int timeoutSec = Math.max(5, appProperties.getLlm().getTimeoutSeconds());
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(10, timeoutSec)));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSec));

        this.restClient = RestClient.builder()
                .baseUrl(this.baseUrl)
                .requestFactory(factory)
                .build();

        this.streamingHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(10, timeoutSec)))
                .build();
    }

    @Override
    public LlmResult chat(String systemPrompt, String userPrompt, double temperature, boolean jsonMode) {
        String apiKey = requireApiKey();

        Map<String, Object> body = buildPayload(systemPrompt, userPrompt, temperature, jsonMode, false);

        JsonNode root = restClient.post()
                .uri("/v1/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);

        if (root == null || root.path("choices").isEmpty()) {
            throw new IllegalStateException("DeepSeek API returned empty choices");
        }

        String content = root.path("choices").get(0).path("message").path("content").asText("");
        int promptTokens = root.path("usage").path("prompt_tokens").asInt(0);
        int completionTokens = root.path("usage").path("completion_tokens").asInt(0);

        log.debug("DeepSeek sync completed: model={}, promptTokens={}, completionTokens={}",
                appProperties.getLlm().getModel(), promptTokens, completionTokens);
        return new LlmResult(content, promptTokens, completionTokens);
    }

    @Override
    public LlmResult streamChat(String systemPrompt, String userPrompt, double temperature, Consumer<String> onDelta) {
        String apiKey = requireApiKey();
        int timeoutSec = Math.max(10, appProperties.getLlm().getTimeoutSeconds());

        try {
            Map<String, Object> body = buildPayload(systemPrompt, userPrompt, temperature, false, true);
            String jsonBody = objectMapper.writeValueAsString(body);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/chat/completions"))
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<Stream<String>> response = streamingHttpClient.send(
                    request, HttpResponse.BodyHandlers.ofLines());

            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("DeepSeek streaming HTTP error: " + response.statusCode());
            }

            StringBuilder fullText = new StringBuilder();
            int[] usage = new int[2]; // [0]=promptTokens, [1]=completionTokens

            try (Stream<String> lines = response.body()) {
                lines.forEach(line -> {
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("data:")) {
                        return;
                    }
                    String data = trimmed.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) {
                        return;
                    }
                    try {
                        JsonNode node = objectMapper.readTree(data);
                        JsonNode choices = node.path("choices");
                        if (choices.isArray() && !choices.isEmpty()) {
                            String delta = choices.get(0).path("delta").path("content").asText("");
                            if (!delta.isEmpty()) {
                                fullText.append(delta);
                                if (onDelta != null) {
                                    onDelta.accept(delta);
                                }
                            }
                        }
                        JsonNode usageNode = node.path("usage");
                        if (usageNode.isObject()) {
                            usage[0] = usageNode.path("prompt_tokens").asInt(usage[0]);
                            usage[1] = usageNode.path("completion_tokens").asInt(usage[1]);
                        }
                    } catch (Exception parseErr) {
                        log.debug("Ignoring non-JSON SSE line: {}", parseErr.getMessage());
                    }
                });
            }

            return new LlmResult(fullText.toString(), usage[0], usage[1]);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("DeepSeek stream interrupted", ie);
        } catch (IOException e) {
            throw new IllegalStateException("DeepSeek stream I/O error: " + e.getMessage(), e);
        }
    }

    private Map<String, Object> buildPayload(String systemPrompt,
                                             String userPrompt,
                                             double temperature,
                                             boolean jsonMode,
                                             boolean stream) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", appProperties.getLlm().getModel());
        body.put("temperature", temperature);
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ));
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        if (stream) {
            body.put("stream", true);
            body.put("stream_options", Map.of("include_usage", true));
        }
        return body;
    }

    private String requireApiKey() {
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "DeepSeek API key is missing. Set DEEPSEEK_API_KEY env var or app.llm.api-key-file.");
        }
        return apiKey;
    }

    public String resolveApiKey() {
        if (cachedApiKey != null && !cachedApiKey.isBlank()) {
            return cachedApiKey;
        }
        String direct = appProperties.getLlm().getApiKey();
        if (direct != null && !direct.isBlank()) {
            cachedApiKey = cleanKey(direct);
            return cachedApiKey;
        }
        String keyFile = appProperties.getLlm().getApiKeyFile();
        if (keyFile != null && !keyFile.isBlank()) {
            Path p = Path.of(keyFile);
            if (Files.isRegularFile(p)) {
                try {
                    String raw = Files.readString(p, StandardCharsets.UTF_8);
                    for (String line : raw.split("\\R")) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                            continue;
                        }
                        if (trimmed.contains("=")) {
                            trimmed = trimmed.substring(trimmed.indexOf('=') + 1).trim();
                        }
                        String cleaned = cleanKey(trimmed);
                        if (!cleaned.isBlank()) {
                            cachedApiKey = cleaned;
                            log.info("Loaded DeepSeek API key from external file: {}", p.getFileName());
                            return cachedApiKey;
                        }
                    }
                } catch (IOException e) {
                    log.error("Failed to read API key file: {}", keyFile, e);
                }
            }
        }
        return "";
    }

    private String cleanKey(String raw) {
        return raw.replace("\uFEFF", "")
                .replace("\"", "")
                .replace("'", "")
                .trim();
    }

    private String trimTrailingSlash(String url) {
        if (url == null) {
            return "https://api.deepseek.com";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
