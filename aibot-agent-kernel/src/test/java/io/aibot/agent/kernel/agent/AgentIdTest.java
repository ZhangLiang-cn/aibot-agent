package io.aibot.agent.kernel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

class AgentIdTest {

    @Test
    void createsUniqueIdentifiers() {
        AgentId first = AgentId.newId();
        AgentId second = AgentId.newId();

        assertNotNull(first.value());
        assertNotNull(second.value());
        assertNotEquals(first, second);
        assertEquals(first.value().toString(), first.toString());
    }
}
