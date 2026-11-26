package io.aibot.agent.chat;
public record ChatRequest(String agentId,String conversationId,String message,java.util.List<String> skillIds,java.util.List<String> expertIds,String modelId,java.util.List<String> attachmentIds,String mode) {
 public ChatRequest(String a,String c,String m){this(a,c,m,null,null,null,null,null);}
 public ChatRequest(String a,String c,String m,java.util.List<String> s){this(a,c,m,s,null,null,null,null);}
 public ChatRequest(String a,String c,String m,java.util.List<String> s,java.util.List<String> e){this(a,c,m,s,e,null,null,null);}
}
