package io.aibot.agent.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ModelConnectionTesterTest {
    @Test
    void buildsChatCompletionEndpointFromVersionedBaseUrl() {
        assertEquals("https://api.example.com/v1/chat/completions",
                ModelConnectionTester.chatEndpoint("https://api.example.com/v1/").toString());
    }

    @Test
    void preservesCompatibleModePath() {
        assertEquals("https://api.example.com/compatible-mode/v1/chat/completions",
                ModelConnectionTester.chatEndpoint("https://api.example.com/compatible-mode/v1").toString());
    }

    @Test
    void doesNotDuplicateChatCompletionPath() {
        assertEquals("https://api.example.com/custom/chat/completions",
                ModelConnectionTester.chatEndpoint("https://api.example.com/custom/chat/completions").toString());
    }
}
