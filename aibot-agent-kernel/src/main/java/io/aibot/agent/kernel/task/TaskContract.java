package io.aibot.agent.kernel.task;

import java.util.List;
import java.util.Objects;

/** A task contract makes the expected outcome and acceptance criteria explicit. */
public record TaskContract(
        String title,
        String objective,
        List<String> acceptanceCriteria) {

    public TaskContract {
        title = requireText(title, "title");
        objective = requireText(objective, "objective");
        Objects.requireNonNull(acceptanceCriteria, "acceptanceCriteria");
        acceptanceCriteria = List.copyOf(acceptanceCriteria);
        if (acceptanceCriteria.isEmpty() || acceptanceCriteria.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("At least one non-blank acceptance criterion is required");
        }
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
