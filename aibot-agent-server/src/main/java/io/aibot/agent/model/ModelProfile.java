package io.aibot.agent.model;
public record ModelProfile(String id, String name, String provider, String baseUrl, String model,
        String apiKey, double temperature, int maxTokens, boolean enabled, String createdAt, String updatedAt) {}
