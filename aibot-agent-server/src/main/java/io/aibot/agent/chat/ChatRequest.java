package io.aibot.agent.chat;
public record ChatRequest(String agentId,String conversationId,String message,java.util.List<String> skillIds,java.util.List<String> expertIds) {
    public ChatRequest(String agentId,String conversationId,String message){this(agentId,conversationId,message,null,null);}
    public ChatRequest(String agentId,String conversationId,String message,java.util.List<String> skillIds){this(agentId,conversationId,message,skillIds,null);}
}
