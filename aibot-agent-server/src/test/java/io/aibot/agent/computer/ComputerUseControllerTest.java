package io.aibot.agent.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.junit.jupiter.api.Assertions.assertThrows;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ComputerUseControllerTest {
    @Autowired ComputerUseService computer;

    @Test
    void revokedInputCannotExecuteEvenInAutomaticMode() {
        try {
            computer.updatePermission(new ComputerUseService.PermissionRequest(true, false, true, "automatic"));
            computer.updatePermission(new ComputerUseService.PermissionRequest(true, false, false, "automatic"));
            var args = JsonMapper.builder().build().createObjectNode().put("direction", "down").put("amount", 1);
            var error = assertThrows(ResponseStatusException.class,
                () -> computer.execute("computer_scroll", args, "revoked-task", null));
            assertEquals(403, error.getStatusCode().value());
        } finally {
            computer.updatePermission(new ComputerUseService.PermissionRequest(false, false, false, "ask"));
        }
    }

    @Test
    void computerPermissionsAreOptInAndCanBeRevoked() {
        assertFalse((Boolean) computer.status().get("enabled"));
        assertFalse((Boolean) computer.status().get("screenCaptureEnabled"));
        assertFalse((Boolean) computer.status().get("inputControlEnabled"));
        assertEquals("ask", computer.status().get("approvalMode"));

        try {
            computer.updatePermission(new ComputerUseService.PermissionRequest(true, true, true, "ask"));
            assertTrue((Boolean) computer.status().get("enabled"));
            if ((Boolean) computer.status().get("available")) {
                assertTrue((Boolean) computer.status().get("screenCaptureEnabled"));
                assertTrue((Boolean) computer.status().get("inputControlEnabled"));
            } else {
                assertFalse((Boolean) computer.status().get("screenCaptureEnabled"));
                assertFalse((Boolean) computer.status().get("inputControlEnabled"));
            }
        } finally {
            computer.updatePermission(new ComputerUseService.PermissionRequest(false, false, false, "ask"));
        }

        assertFalse((Boolean) computer.status().get("enabled"));
        assertTrue(computer.toolDefinitions().isEmpty());
    }
}
