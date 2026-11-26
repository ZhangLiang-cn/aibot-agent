package io.aibot.agent.kernel.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class TaskContractTest {

    @Test
    void requiresAnExplicitAcceptanceCriterion() {
        assertThrows(IllegalArgumentException.class,
                () -> new TaskContract("Research", "Compare providers", List.of()));
    }

    @Test
    void storesAnImmutableCopyOfAcceptanceCriteria() {
        var criteria = new java.util.ArrayList<>(List.of("Cite sources"));
        var contract = new TaskContract("Research", "Compare providers", criteria);
        criteria.add("Invent a result");

        assertEquals(List.of("Cite sources"), contract.acceptanceCriteria());
    }
}
