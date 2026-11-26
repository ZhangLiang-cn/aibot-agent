package io.aibot.agent.api.dto;

public record SystemStatusResponse(
        String product,
        String version,
        String status,
        int javaVersion) {
}
