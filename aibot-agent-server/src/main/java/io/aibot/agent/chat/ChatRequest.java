package io.aibot.agent.chat;
public record ChatRequest(String agentId, String conversationId, String message, java.util.List<String> skillIds) {
    public ChatRequest(String agentId, String conversationId, String message) {this(agentId,conversationId,message,null);}
}
