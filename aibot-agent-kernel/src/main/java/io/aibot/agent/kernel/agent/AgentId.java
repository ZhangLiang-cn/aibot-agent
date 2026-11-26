package io.aibot.agent.kernel.agent;

import java.util.Objects;
import java.util.UUID;

/** Strongly typed identifier for an Agent. */
public record AgentId(UUID value) {

    public AgentId {
        Objects.requireNonNull(value, "Agent ID value must not be null");
    }

    public static AgentId newId() {
        return new AgentId(UUID.randomUUID());
    }

    public static AgentId from(String value) {
        return new AgentId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
