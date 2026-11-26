package io.aibot.agent.extension;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.web.server.ResponseStatusException;
class McpControllerTest {
 @Test void permitsHttpsAndLoopback(){assertEquals("https",McpController.endpoint("https://example.com/mcp").getScheme());assertEquals("127.0.0.1",McpController.endpoint("http://127.0.0.1:1234/mcp").getHost());}
 @Test void rejectsUnsafeUri(){assertThrows(ResponseStatusException.class,()->McpController.endpoint("file:///etc/passwd"));assertThrows(ResponseStatusException.class,()->McpController.endpoint("http://example.com/mcp"));}
}
