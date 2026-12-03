package vn.rikkei.libra.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.libra.common.BusinessException;

/**
 * Client gọi Chat Completions API kiểu OpenAI bằng {@link HttpClient}.
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final double TEMPERATURE = 0.2;
    private static final long MAX_RETRY_AFTER_MS = 3_000L;
    private static final long DEFAULT_429_WAIT_MS = 200L;

    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final Duration timeout;
    private final HttpClient httpClient;

    public LlmClient(ObjectMapper objectMapper,
                     @Value("${llm.base-url}") String baseUrl,
                     @Value("${llm.api-key}") String apiKey,
                     @Value("${llm.model}") String model,
                     @Value("${llm.timeout-seconds}") int timeoutSeconds) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .build();
    }

    public String getModel() {
        return model;
    }

    /**
     * Gửi tin system và user tới LLM, trả về nội dung {@code choices[0].message.content}
     * (hoặc ném {@link BusinessException} 503 khi lỗi kết nối/timeout/HTTP 4xx-5xx).
     */
    public String completeJson(String systemPrompt, String userQuery) {
        String endpoint = stripTrailingSlash(baseUrl) + "/chat/completions";
        String requestBody = serializeBody(systemPrompt, userQuery);

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            log.warn("URL LLM không hợp lệ");
            throw unavailable();
        }

        HttpResponse<String> response = sendOnce(request);
        if (response.statusCode() == HttpStatus.TOO_MANY_REQUESTS.value()) {
            long waitMs = resolveRetryAfterMs(response);
            sleepQuietly(waitMs);
            response = sendOnce(request);
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.warn("Dịch vụ LLM trả HTTP {}", response.statusCode());
            throw unavailable();
        }

        return response.body();
    }

    private HttpResponse<String> sendOnce(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Yêu cầu LLM bị gián đoạn");
            throw unavailable();
        } catch (IOException ex) {
            log.warn("Không gọi được dịch vụ LLM: {}", ex.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static long resolveRetryAfterMs(HttpResponse<String> response) {
        String header = response.headers().firstValue("Retry-After").orElse(null);
        if (header == null || header.isBlank()) {
            return DEFAULT_429_WAIT_MS;
        }
        try {
            long seconds = Long.parseLong(header.trim());
            if (seconds < 0) {
                return DEFAULT_429_WAIT_MS;
            }
            return Math.min(seconds * 1_000L, MAX_RETRY_AFTER_MS);
        } catch (NumberFormatException ex) {
            return DEFAULT_429_WAIT_MS;
        }
    }

    private static void sleepQuietly(long waitMs) {
        if (waitMs <= 0) {
            return;
        }
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    /**
     * Trích xuất {@code choices[0].message.content} từ phản hồi JSON của LLM.
     * Trả về {@code null} nếu cấu trúc JSON không hợp lệ hoặc thiếu trường.
     */
    public String extractMessageContent(String rawResponseBody) {
        if (rawResponseBody == null || rawResponseBody.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(rawResponseBody);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            return content.isTextual() ? content.asText() : null;
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private String serializeBody(String systemPrompt, String userQuery) {
        Map<String, Object> payload = Map.of(
                "model", model,
                "temperature", TEMPERATURE,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userQuery)));
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw unavailable();
        }
    }

    private static String stripTrailingSlash(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    private static BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                "Dịch vụ AI tạm thời không khả dụng");
    }
}
