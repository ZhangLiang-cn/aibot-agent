package io.aibot.agent.kernel.task;

import java.util.Objects;
import java.util.UUID;

/** Strongly typed identifier for a durable task. */
public record TaskId(UUID value) {

    public TaskId {
        Objects.requireNonNull(value, "Task ID value must not be null");
    }

    public static TaskId newId() {
        return new TaskId(UUID.randomUUID());
    }

    public static TaskId from(String value) {
        return new TaskId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
