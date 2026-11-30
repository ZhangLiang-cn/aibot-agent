package io.aibot.agent.model;
public record ModelProfileView(String id, String name, String provider, String baseUrl, String model,
        boolean apiKeyConfigured, double temperature, int maxTokens, boolean enabled, String createdAt, String updatedAt,
        String healthStatus, String lastError, String lastCheckedAt) {}
