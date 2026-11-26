package io.aibot.agent.model;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ModelConnectionTester {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final ObjectMapper mapper;

    public ModelConnectionTester(ObjectMapper mapper) { this.mapper = mapper; }

    public Map<String, Object> test(ModelProfile profile) {
        try {
            Map<String, Object> payload = Map.of(
                    "model", profile.model(),
                    "messages", List.of(Map.of("role", "user", "content", "请只回复：连接成功")),
                    "stream", false,
                    "max_tokens", 32);
            HttpRequest request = HttpRequest.newBuilder(chatEndpoint(profile.baseUrl()))
                    .timeout(Duration.ofSeconds(45))
                    .header("Authorization", "Bearer " + profile.apiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("模型服务返回 HTTP " + response.statusCode() + "：" + response.body());
            }
            JsonNode root = mapper.readTree(response.body());
            String reply = root.path("choices").path(0).path("message").path("content").asString("");
            return Map.of("success", true, "message", "模型连接成功", "reply", reply);
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? "未知错误" : exception.getMessage();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "模型连接失败：" + (message.length() > 500 ? message.substring(0, 500) : message), exception);
        }
    }

    public static URI chatEndpoint(String baseUrl) {
        String normalized = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        if (normalized.endsWith("/chat/completions")) return URI.create(normalized);
        if (normalized.endsWith("/v1")) return URI.create(normalized + "/chat/completions");
        return URI.create(normalized + "/v1/chat/completions");
    }
}
