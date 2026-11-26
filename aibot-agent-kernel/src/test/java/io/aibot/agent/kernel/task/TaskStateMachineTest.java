package io.aibot.agent.kernel.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TaskStateMachineTest {

    private final TaskStateMachine stateMachine = new TaskStateMachine();

    @Test
    void allowsTheNormalExecutionPath() {
        assertEquals(TaskStatus.PENDING,
                stateMachine.transition(TaskStatus.DRAFT, TaskStatus.PENDING));
        assertEquals(TaskStatus.READY,
                stateMachine.transition(TaskStatus.PENDING, TaskStatus.READY));
        assertEquals(TaskStatus.RUNNING,
                stateMachine.transition(TaskStatus.READY, TaskStatus.RUNNING));
        assertEquals(TaskStatus.SUCCEEDED,
                stateMachine.transition(TaskStatus.RUNNING, TaskStatus.SUCCEEDED));
    }

    @Test
    void requiresApprovalBeforeResumingAGatedTask() {
        assertTrue(stateMachine.canTransition(TaskStatus.RUNNING, TaskStatus.WAITING_APPROVAL));
        assertTrue(stateMachine.canTransition(TaskStatus.WAITING_APPROVAL, TaskStatus.READY));
        assertFalse(stateMachine.canTransition(TaskStatus.WAITING_APPROVAL, TaskStatus.SUCCEEDED));
    }

    @Test
    void rejectsIllegalAndTerminalTransitions() {
        assertThrows(IllegalStateException.class,
                () -> stateMachine.transition(TaskStatus.DRAFT, TaskStatus.RUNNING));
        assertFalse(stateMachine.canTransition(TaskStatus.SUCCEEDED, TaskStatus.READY));
        assertFalse(stateMachine.canTransition(TaskStatus.CANCELLED, TaskStatus.PENDING));
    }
}
