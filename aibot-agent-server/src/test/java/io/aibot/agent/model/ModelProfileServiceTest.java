package io.aibot.agent.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = "aibot.data-dir=target/test-aibot-data")
class ModelProfileServiceTest {
    @Autowired
    private ModelProfileService models;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clearDatabase() {
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM conversations");
        jdbc.update("DELETE FROM agents");
        jdbc.update("DELETE FROM model_profiles");
    }

    @Test
    void storesModelSecretEncryptedAndReturnsOnlyConfigurationStatus() {
        ModelProfileView saved = models.save(new ModelProfileRequest(
                null, "测试模型", "OpenAI 兼容接口", "https://api.example.com/v1",
                "test-model", "sk-local-test-key", 0.7, 2048, true));

        assertTrue(saved.apiKeyConfigured());
        assertEquals("sk-local-test-key", models.get(saved.id()).apiKey());
        assertEquals(1, models.list().size());
    }

    @Test
    void keepsExistingSecretWhenEditingWithoutAReplacementKey() {
        ModelProfileView created = models.save(new ModelProfileRequest(
                null, "测试模型", "OpenAI 兼容接口", "https://api.example.com/v1",
                "test-model", "sk-local-test-key", 0.7, 2048, true));

        ModelProfileView updated = models.save(new ModelProfileRequest(
                created.id(), "更新后的名称", "OpenAI 兼容接口", "https://api.example.com/v1",
                "test-model-v2", "", 0.4, 4096, true));

        assertEquals("更新后的名称", updated.name());
        assertEquals("sk-local-test-key", models.get(created.id()).apiKey());
    }
}
