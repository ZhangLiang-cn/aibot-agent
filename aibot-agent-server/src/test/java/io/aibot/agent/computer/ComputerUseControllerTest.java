package io.aibot.agent.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ComputerUseControllerTest {
    @Autowired ComputerUseService computer;

    @Test
    void computerPermissionsAreOptInAndCanBeRevoked() {
        assertFalse((Boolean) computer.status().get("enabled"));
        assertFalse((Boolean) computer.status().get("screenCaptureEnabled"));
        assertFalse((Boolean) computer.status().get("inputControlEnabled"));
        assertEquals("ask", computer.status().get("approvalMode"));

        try {
            computer.updatePermission(new ComputerUseService.PermissionRequest(true, true, true, "ask"));
            assertTrue((Boolean) computer.status().get("enabled"));
            assertTrue((Boolean) computer.status().get("screenCaptureEnabled"));
            assertTrue((Boolean) computer.status().get("inputControlEnabled"));
        } finally {
            computer.updatePermission(new ComputerUseService.PermissionRequest(false, false, false, "ask"));
        }

        assertFalse((Boolean) computer.status().get("enabled"));
        assertTrue(computer.toolDefinitions().isEmpty());
    }
}
