package io.aibot.agent.agent;
public record AgentProfile(String id, String name, String description, String avatar,
        String modelProfileId, String systemPrompt, String createdAt, String updatedAt) {}
