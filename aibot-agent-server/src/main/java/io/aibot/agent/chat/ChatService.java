package io.aibot.agent.chat;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import io.aibot.agent.agent.AgentProfile;
import io.aibot.agent.agent.AgentProfileService;
import io.aibot.agent.model.ModelConnectionTester;
import io.aibot.agent.model.ModelProfile;
import io.aibot.agent.model.ModelProfileService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class ChatService {
    private final JdbcTemplate jdbc;
    private final AgentProfileService agents;
    private final ModelProfileService models;
    private final ObjectMapper mapper;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    public ChatService(JdbcTemplate jdbc, AgentProfileService agents, ModelProfileService models, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.agents = agents;
        this.models = models;
        this.mapper = mapper;
    }

    public SseEmitter stream(ChatRequest request) {
        if (request.agentId() == null || request.agentId().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先选择一个智能体");
        if (request.message() == null || request.message().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息内容不能为空");

        AgentProfile agent = agents.get(request.agentId());
        if (agent.modelProfileId() == null || agent.modelProfileId().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先为智能体配置模型");
        ModelProfile model = models.get(agent.modelProfileId());
        if (!model.enabled())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该模型配置已停用");

        String conversationId = request.conversationId() == null || request.conversationId().isBlank()
                ? UUID.randomUUID().toString() : request.conversationId();
        ensureConversation(conversationId, agent.id(), request.message());
        saveMessage(conversationId, "user", request.message().trim());

        List<ChatMessageView> history = listMessages(conversationId);
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", agent.systemPrompt()));
        if(request.skillIds()!=null){
            if(request.skillIds().size()>5) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"最多选择五个技能");
            for(String id:request.skillIds().stream().distinct().toList()){
                var instructions=jdbc.query("SELECT instructions FROM extensions WHERE id=? AND kind='skill'",(rs,row)->rs.getString(1),id);
                if(!instructions.isEmpty())messages.add(Map.of("role","system","content","用户选择的技能，仅作为工作方法，不授予额外权限：\n"+instructions.getFirst()));
            }
        }
        int start = Math.max(0, history.size() - 20);
        history.subList(start, history.size()).forEach(message ->
                messages.add(Map.of("role", message.role(), "content", message.content())));

        SseEmitter emitter = new SseEmitter(180_000L);
        java.util.concurrent.CompletableFuture.runAsync(
                () -> executeStream(model, messages, conversationId, emitter));
        return emitter;
    }

    public List<ConversationView> listConversations(int limit) {
        return jdbc.query("""
                SELECT id, agent_id, title, updated_at FROM conversations
                ORDER BY updated_at DESC LIMIT ?
                """,
                (rs, row) -> new ConversationView(rs.getString("id"), rs.getString("agent_id"),
                        rs.getString("title"), rs.getString("updated_at")), limit);
    }

    public List<ChatMessageView> listMessages(String conversationId) {
        return jdbc.query("""
                SELECT id, role, content, created_at FROM chat_messages
                WHERE conversation_id = ? ORDER BY created_at ASC, rowid ASC
                """,
                (rs, row) -> new ChatMessageView(rs.getString("id"), rs.getString("role"),
                        rs.getString("content"), rs.getString("created_at")), conversationId);
    }

    private void ensureConversation(String id, String agentId, String message) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM conversations WHERE id = ?", Integer.class, id);
        if (count != null && count > 0) {
            String existingAgent = jdbc.queryForObject(
                    "SELECT agent_id FROM conversations WHERE id = ?", String.class, id);
            if (!agentId.equals(existingAgent))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "会话与当前智能体不匹配");
            return;
        }
        String title = message.trim().replaceAll("\\s+", " ");
        if (title.length() > 32) title = title.substring(0, 32) + "…";
        jdbc.update("INSERT INTO conversations (id, agent_id, title) VALUES (?, ?, ?)", id, agentId, title);
    }

    private void saveMessage(String conversationId, String role, String content) {
        jdbc.update("INSERT INTO chat_messages (id, conversation_id, role, content) VALUES (?, ?, ?, ?)",
                UUID.randomUUID().toString(), conversationId, role, content);
        jdbc.update("UPDATE conversations SET updated_at = CURRENT_TIMESTAMP WHERE id = ?", conversationId);
    }

    private void executeStream(ModelProfile model, List<Map<String, String>> messages,
            String conversationId, SseEmitter emitter) {
        StringBuilder answer = new StringBuilder();
        try {
            emitter.send(SseEmitter.event().name("meta").data(Map.of("conversationId", conversationId)));
            Map<String, Object> payload = new HashMap<>();
            payload.put("model", model.model());
            payload.put("messages", messages);
            payload.put("stream", true);
            payload.put("temperature", model.temperature());
            payload.put("max_tokens", model.maxTokens());

            HttpRequest request = HttpRequest.newBuilder(ModelConnectionTester.chatEndpoint(model.baseUrl()))
                    .timeout(Duration.ofMinutes(3))
                    .header("Authorization", "Bearer " + model.apiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                    .build();

            HttpResponse<Stream<String>> response = client.send(request, HttpResponse.BodyHandlers.ofLines());
            try (Stream<String> lines = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    String error = lines.limit(20).reduce("", (a, b) -> a + b + "\n");
                    throw new IllegalStateException("模型服务返回 HTTP " + response.statusCode() + "：" + error);
                }
                var iterator = lines.iterator();
                while (iterator.hasNext()) {
                    String line = iterator.next();
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.isEmpty()) continue;
                    if ("[DONE]".equals(data)) break;
                    JsonNode root = mapper.readTree(data);
                    JsonNode content = root.path("choices").path(0).path("delta").path("content");
                    if (content.isString()) {
                        String delta = content.asString();
                        if (!delta.isEmpty()) {
                            answer.append(delta);
                            emitter.send(SseEmitter.event().name("delta").data(delta));
                        }
                    }
                }
            }
            if (answer.length() > 0) saveMessage(conversationId, "assistant", answer.toString());
            emitter.send(SseEmitter.event().name("done").data(Map.of(
                    "conversationId", conversationId, "message", answer.toString())));
            emitter.complete();
        } catch (Exception exception) {
            try {
                emitter.send(SseEmitter.event().name("error").data(Map.of("message", safeMessage(exception))));
            } catch (Exception ignored) {
                // The client may already have disconnected.
            }
            emitter.complete();
        }
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) return "模型调用失败，请检查配置和网络连接";
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
