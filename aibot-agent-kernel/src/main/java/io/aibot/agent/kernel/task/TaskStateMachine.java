package io.aibot.agent.kernel.task;

import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure domain policy for legal task status transitions.
 *
 * Persistence, authorization, event recording, and concurrency control belong
 * to the application layer; this class only validates the state graph.
 */
public final class TaskStateMachine {

    private static final Map<TaskStatus, Set<TaskStatus>> TRANSITIONS = Map.of(
            TaskStatus.DRAFT, EnumSet.of(TaskStatus.PENDING, TaskStatus.CANCELLED),
            TaskStatus.PENDING, EnumSet.of(TaskStatus.READY, TaskStatus.FAILED, TaskStatus.CANCELLED),
            TaskStatus.READY, EnumSet.of(TaskStatus.RUNNING, TaskStatus.CANCELLED),
            TaskStatus.RUNNING, EnumSet.of(
                    TaskStatus.WAITING_APPROVAL,
                    TaskStatus.SUCCEEDED,
                    TaskStatus.FAILED,
                    TaskStatus.CANCELLED),
            TaskStatus.WAITING_APPROVAL, EnumSet.of(
                    TaskStatus.READY,
                    TaskStatus.FAILED,
                    TaskStatus.CANCELLED),
            TaskStatus.FAILED, EnumSet.of(TaskStatus.READY, TaskStatus.CANCELLED),
            TaskStatus.SUCCEEDED, EnumSet.noneOf(TaskStatus.class),
            TaskStatus.CANCELLED, EnumSet.noneOf(TaskStatus.class));

    public boolean canTransition(TaskStatus current, TaskStatus next) {
        Objects.requireNonNull(current, "Current status must not be null");
        Objects.requireNonNull(next, "Next status must not be null");
        return TRANSITIONS.get(current).contains(next);
    }

    public TaskStatus transition(TaskStatus current, TaskStatus next) {
        if (!canTransition(current, next)) {
            throw new IllegalStateException("Illegal task transition: " + current + " -> " + next);
        }
        return next;
    }
}
