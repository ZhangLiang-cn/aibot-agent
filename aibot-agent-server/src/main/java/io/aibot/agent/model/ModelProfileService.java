package io.aibot.agent.model;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import io.aibot.agent.security.LocalSecretCipher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ModelProfileService {
    private final JdbcTemplate jdbc;
    private final LocalSecretCipher cipher;

    public ModelProfileService(JdbcTemplate jdbc, LocalSecretCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    public List<ModelProfileView> list() {
        List<ModelProfile> profiles = jdbc.query("SELECT * FROM model_profiles ORDER BY updated_at DESC",
                (rs, row) -> map(rs));
        return profiles.stream().map(this::view).toList();
    }

    public ModelProfile get(String id) {
        return jdbc.query("SELECT * FROM model_profiles WHERE id = ?", (rs, row) -> map(rs), id)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "模型配置不存在"));
    }

    @Transactional
    public ModelProfileView save(ModelProfileRequest request) {
        String name = required(request.name(), "模型配置名称不能为空");
        String baseUrl = required(request.baseUrl(), "API 地址不能为空");
        String model = required(request.model(), "模型名称不能为空");
        String provider = request.provider() == null || request.provider().isBlank()
                ? "OpenAI 兼容接口" : request.provider().trim();
        String id = request.id() == null || request.id().isBlank()
                ? UUID.randomUUID().toString() : request.id();

        ModelProfile existing = jdbc.query("SELECT * FROM model_profiles WHERE id = ?",
                (rs, row) -> map(rs), id).stream().findFirst().orElse(null);
        String apiKey = request.apiKey() == null || request.apiKey().isBlank()
                ? (existing == null ? "" : existing.apiKey()) : request.apiKey().trim();
        if (apiKey.isBlank() && !java.util.Set.of("Ollama", "LM Studio").contains(provider)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写 API 密钥");
        }

        double temperature = request.temperature() == null ? 0.7 : request.temperature();
        int maxTokens = request.maxTokens() == null ? 4096 : request.maxTokens();
        if (temperature < 0 || temperature > 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "温度参数必须在 0 到 2 之间");
        }
        if (maxTokens < 1 || maxTokens > 131072) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "最大输出长度不合法");
        }

        jdbc.update("""
                INSERT INTO model_profiles
                  (id, name, provider, base_url, model_name, api_key_encrypted, temperature, max_tokens, enabled, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT(id) DO UPDATE SET
                  name=excluded.name, provider=excluded.provider, base_url=excluded.base_url,
                  model_name=excluded.model_name, api_key_encrypted=excluded.api_key_encrypted,
                  temperature=excluded.temperature, max_tokens=excluded.max_tokens,
                  enabled=excluded.enabled, updated_at=CURRENT_TIMESTAMP
                """,
                id, name, provider, baseUrl, model, cipher.encrypt(apiKey), temperature, maxTokens,
                request.enabled() == null || request.enabled() ? 1 : 0);
        if (existing == null || !existing.provider().equals(provider) || !existing.baseUrl().equals(baseUrl) || !existing.model().equals(model)
                || !existing.apiKey().equals(apiKey)) recordHealth(id, "UNKNOWN", "");
        return view(get(id));
    }

    @Transactional
    public void delete(String id) {
        jdbc.update("DELETE FROM app_settings WHERE key IN (?, ?, ?)",
                "model_health:" + id + ":status", "model_health:" + id + ":error", "model_health:" + id + ":checkedAt");
        jdbc.update("DELETE FROM model_profiles WHERE id = ?", id);
        jdbc.update("UPDATE agents SET model_profile_id = NULL WHERE model_profile_id = ?", id);
    }

    private ModelProfile map(ResultSet rs) throws SQLException {
        return new ModelProfile(rs.getString("id"), rs.getString("name"), rs.getString("provider"),
                rs.getString("base_url"), rs.getString("model_name"),
                cipher.decrypt(rs.getString("api_key_encrypted")), rs.getDouble("temperature"),
                rs.getInt("max_tokens"), rs.getInt("enabled") == 1,
                rs.getString("created_at"), rs.getString("updated_at"));
    }

    public void recordHealth(String id, String status, String error) {
        jdbc.update("INSERT INTO app_settings(key,value) VALUES (?,?), (?,?), (?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",
                "model_health:" + id + ":status", status == null ? "UNKNOWN" : status,
                "model_health:" + id + ":error", error == null ? "" : error.substring(0, Math.min(300, error.length())),
                "model_health:" + id + ":checkedAt", status == null || "UNKNOWN".equals(status) ? "" : java.time.Instant.now().toString());
    }
    private ModelProfileView view(ModelProfile p) {
        String prefix = "model_health:" + p.id() + ":";
        java.util.Map<String, String> health = new java.util.HashMap<>();
        jdbc.query("SELECT key, value FROM app_settings WHERE key IN (?, ?, ?)",
                rs -> { health.put(rs.getString(1), rs.getString(2)); },
                prefix + "status", prefix + "error", prefix + "checkedAt");
        String status = health.getOrDefault(prefix + "status", "UNKNOWN");
        return new ModelProfileView(p.id(), p.name(), p.provider(), p.baseUrl(), p.model(),
                !p.apiKey().isBlank(), p.temperature(), p.maxTokens(), p.enabled(), p.createdAt(), p.updatedAt(),
                status, health.getOrDefault(prefix + "error", ""),
                "UNKNOWN".equals(status) ? "" : health.getOrDefault(prefix + "checkedAt", ""));
    }

    private String required(String value, String message) {
        if (value == null || value.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        return value.trim();
    }
}
