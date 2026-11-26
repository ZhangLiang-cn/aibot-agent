package io.aibot.agent.model;
public record ModelProfileRequest(String id, String name, String provider, String baseUrl, String model,
        String apiKey, Double temperature, Integer maxTokens, Boolean enabled) {}
