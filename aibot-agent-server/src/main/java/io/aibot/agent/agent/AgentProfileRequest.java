package io.aibot.agent.agent;
public record AgentProfileRequest(String id, String name, String description, String avatar,
        String modelProfileId, String systemPrompt) {}
