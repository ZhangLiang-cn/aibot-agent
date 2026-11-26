package io.aibot.agent.kernel.task;

/**
 * Initial durable task lifecycle. Legal transitions are enforced by the
 * application layer; this enum defines shared domain vocabulary only.
 */
public enum TaskStatus {
    DRAFT,
    PENDING,
    READY,
    RUNNING,
    WAITING_APPROVAL,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
