package io.aibot.agent.chat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;

class ChatRequestCompatibilityTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void legacyRequestCanOmitNewOptions() throws Exception {
        var request = mapper.readValue("""
                {"agentId":"assistant","message":"你好","mode":"chat"}
                """, ChatRequest.class);
        assertEquals("你好", request.message());
        assertNull(request.connectorContexts());
        assertNull(request.deepThinking());
        assertDoesNotThrow(() -> ChatService.validateConnectorContexts(request.connectorContexts()));
    }

    @Test
    void connectorContextIsBoundedAndValidatedBeforeUse() throws Exception {
        var request = mapper.readValue("""
                {"agentId":"assistant","message":"参考资料","deepThinking":true,
                 "connectorContexts":[{"label":"本地工具","text":"天气晴"}]}
                """,ChatRequest.class);
        assertTrue(request.deepThinking());
        assertEquals("天气晴", request.connectorContexts().getFirst().text());
        assertDoesNotThrow(() -> ChatService.validateConnectorContexts(request.connectorContexts()));
        var item = request.connectorContexts().getFirst();
        var badRequests = List.of(
                List.of(item,item,item,item),
                List.of(new ChatRequest.ConnectorContext(" ", "结果")),
                List.of(new ChatRequest.ConnectorContext("来源","x".repeat(6001))),
                Arrays.asList(item,null)
        );
        for (var contexts : badRequests)
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                    () -> ChatService.validateConnectorContexts(contexts)).getStatusCode());
    }
}
