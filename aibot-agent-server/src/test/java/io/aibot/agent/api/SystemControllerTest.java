package io.aibot.agent.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SystemControllerTest {

    private final SystemController controller = new SystemController();

    @Test
    void exposesSystemStatus() {
        var response = controller.status();

        assertEquals("AIBOT Agent", response.product());
        assertEquals("0.1.0-SNAPSHOT", response.version());
        assertEquals("UP", response.status());
        assertTrue(response.javaVersion() >= 25);
    }
}
