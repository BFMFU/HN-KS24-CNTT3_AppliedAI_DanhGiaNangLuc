package vn.rikkei.helpdesk.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.helpdesk.common.BusinessException;

@Component
class LlmClient {

    private static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(3);

    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newHttpClient();
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final Duration timeout;

    LlmClient(ObjectMapper mapper, @Value("${llm.base-url}") String baseUrl,
              @Value("${llm.api-key}") String apiKey, @Value("${llm.model}") String model,
              @Value("${llm.timeout-seconds}") long timeoutSeconds) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    String model() {
        return model;
    }

    HttpResponse<String> complete(List<Message> messages) {
        if (apiKey.isBlank()) {
            throw unavailable();
        }
        HttpRequest request;
        try {
            String body = mapper.writeValueAsString(new CompletionRequest(model, messages));
            request = HttpRequest.newBuilder(URI.create(baseUrl.strip().replaceFirst("/+$", "") + "/chat/completions"))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            throw unavailable();
        }

        CompletableFuture<HttpResponse<String>> exchange = http.sendAsync(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return exchange.get(timeout.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException | TimeoutException ex) {
            exchange.cancel(true);
            throw unavailable();
        }
    }

    void waitToRetry(HttpResponse<String> response) {
        Duration delay = retryDelay(response.headers().firstValue("Retry-After").orElse("").strip());
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private static Duration retryDelay(String header) {
        if (header.isEmpty()) {
            return Duration.ZERO;
        }
        if (header.chars().allMatch(Character::isDigit)) {
            try {
                return Duration.ofSeconds(Math.min(Long.parseLong(header), MAX_RETRY_DELAY.toSeconds()));
            } catch (NumberFormatException ex) {
                return MAX_RETRY_DELAY;
            }
        }
        try {
            Instant retryAt = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration remaining = Duration.between(Instant.now(), retryAt);
            if (remaining.isNegative()) {
                return Duration.ZERO;
            }
            return remaining.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : remaining;
        } catch (DateTimeParseException ex) {
            return Duration.ZERO;
        }
    }

    static BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                "Dịch vụ AI tạm thời không phản hồi");
    }

    record Message(String role, String content) {
    }

    private record CompletionRequest(String model, List<Message> messages) {
    }
}
