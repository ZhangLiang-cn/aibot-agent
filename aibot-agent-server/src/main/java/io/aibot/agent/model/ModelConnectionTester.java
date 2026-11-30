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
            if (response.statusCode() < 200 || response.statusCode() >= 300) throw new ModelApiException(response.statusCode(), response.body());
            JsonNode root = mapper.readTree(response.body());
            String reply = root.path("choices").path(0).path("message").path("content").asString("");
            validateReply(reply);
            return Map.of("success", true, "message", "模型连接成功", "reply", reply);
        } catch (ModelApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ModelApiException("Model connection failed", exception);
        }
    }

    static void validateReply(String reply) {
        if (reply == null || reply.isBlank()) {
            throw new ModelApiException(502, "Empty or incompatible chat completion");
        }
    }

    public List<String> discover(String baseUrl,String apiKey) {
        try {
            URI uri=modelsEndpoint(baseUrl);
            String host=uri.getHost();
            if(host==null||uri.getUserInfo()!=null||uri.getFragment()!=null||uri.getQuery()!=null||
                !("https".equals(uri.getScheme())||("http".equals(uri.getScheme())&&java.util.Set.of("localhost","127.0.0.1","[::1]").contains(host))))
                throw new IllegalArgumentException();
            var builder=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).GET();
            if(apiKey!=null&&!apiKey.isBlank())builder.header("Authorization","Bearer "+apiKey);
            var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var stream=response.body()){
                if(response.statusCode()<200||response.statusCode()>=300)throw new IllegalStateException();
                byte[] bytes=stream.readNBytes(2*1024*1024+1);
                if(bytes.length>2*1024*1024)throw new IllegalStateException();
                JsonNode data=mapper.readTree(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).path("data");
                if(!data.isArray())throw new IllegalStateException();
                var models=new java.util.TreeSet<String>();
                for(JsonNode entry:data){String id=entry.path("id").asString("");if(!id.isBlank())models.add(id);if(models.size()>=500)break;}
                return List.copyOf(models);
            }
        }catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"厂商未提供可用模型列表或鉴权失败，可直接填写模型 ID");}
    }

    static URI modelsEndpoint(String baseUrl) {
        String endpoint=chatEndpoint(baseUrl).toString();
        return URI.create(endpoint.substring(0,endpoint.length()-"/chat/completions".length())+"/models");
    }

    public static URI chatEndpoint(String baseUrl) {
        String normalized = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        if (normalized.endsWith("/chat/completions")) return URI.create(normalized);
        if (normalized.endsWith("/v1")) return URI.create(normalized + "/chat/completions");
        return URI.create(normalized + "/v1/chat/completions");
    }
}
