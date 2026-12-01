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
    @Autowired
    private io.aibot.agent.security.LocalSecretCipher cipher;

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
    void persistsModelHealthForUiStatus() {
        ModelProfileView created = models.save(new ModelProfileRequest(null, "健康状态测试", "OpenAI 兼容接口",
                "https://api.example.com/v1", "test-model", "sk-health-test-key", 0.7, 2048, true));
        assertEquals("UNKNOWN", created.healthStatus());
        assertEquals("", created.lastCheckedAt());
        models.recordHealth(created.id(), "INSUFFICIENT_BALANCE", "模型服务额度不足。");
        ModelProfileView refreshed = models.list().stream().filter(x -> x.id().equals(created.id())).findFirst().orElseThrow();
        assertEquals("INSUFFICIENT_BALANCE", refreshed.healthStatus());
        assertEquals("模型服务额度不足。", refreshed.lastError());
        assertTrue(refreshed.lastCheckedAt() != null && !refreshed.lastCheckedAt().isBlank());
    }
    @Test
    void restoresHealthInNewServiceInstance() {
        ModelProfileView created = models.save(new ModelProfileRequest(null, "恢复测试", "Ollama",
                "http://localhost:11434/v1", "test-model", "", 0.7, 2048, true));
        models.recordHealth(created.id(), "INVALID_KEY", "密钥无效");
        ModelProfileView before = models.list().stream().filter(x -> x.id().equals(created.id())).findFirst().orElseThrow();
        ModelProfileService restarted = new ModelProfileService(new JdbcTemplate(jdbc.getDataSource()), cipher);
        ModelProfileView restored = restarted.list().stream().filter(x -> x.id().equals(created.id())).findFirst().orElseThrow();
        assertEquals(before.healthStatus(), restored.healthStatus());
        assertEquals(before.lastError(), restored.lastError());
        assertEquals(before.lastCheckedAt(), restored.lastCheckedAt());
        assertTrue(!restored.lastCheckedAt().isBlank());
    }

    @Test
    void resetsHealthWhenProviderChangesAndRemovesHealthOnDelete() {
        ModelProfileView created = models.save(new ModelProfileRequest(null, "测试模型", "OpenAI 兼容接口",
                "https://api.example.com/v1", "test-model", "sk-test-only", 0.7, 2048, true));
        models.recordHealth(created.id(), "INVALID_KEY", "密钥无效");
        ModelProfileView updated = models.save(new ModelProfileRequest(created.id(), "测试模型", "Ollama",
                "https://api.example.com/v1", "test-model", "", 0.7, 2048, true));
        assertEquals("UNKNOWN", updated.healthStatus());
        assertEquals("", updated.lastError());
        assertEquals("", updated.lastCheckedAt());
        models.delete(created.id());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM app_settings WHERE key IN (?, ?, ?)", Integer.class,
                "model_health:" + created.id() + ":status", "model_health:" + created.id() + ":error",
                "model_health:" + created.id() + ":checkedAt"));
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
