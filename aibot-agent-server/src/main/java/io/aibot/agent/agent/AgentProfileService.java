package io.aibot.agent.agent;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AgentProfileService {
    private final JdbcTemplate jdbc;

    public AgentProfileService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<AgentProfile> list() {
        return jdbc.query("SELECT * FROM agents ORDER BY updated_at DESC", this::map);
    }

    public AgentProfile get(String id) {
        return jdbc.query("SELECT * FROM agents WHERE id = ?", this::map, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "智能体不存在"));
    }

    public AgentProfile save(AgentProfileRequest request) {
        if (request.name() == null || request.name().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "智能体名称不能为空");
        if (request.systemPrompt() == null || request.systemPrompt().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写智能体的角色指令");
        String id = request.id() == null || request.id().isBlank() ? UUID.randomUUID().toString() : request.id();
        jdbc.update("""
                INSERT INTO agents (id, name, description, avatar, model_profile_id, system_prompt, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT(id) DO UPDATE SET
                  name=excluded.name, description=excluded.description, avatar=excluded.avatar,
                  model_profile_id=excluded.model_profile_id, system_prompt=excluded.system_prompt,
                  updated_at=CURRENT_TIMESTAMP
                """,
                id, request.name().trim(),
                request.description() == null ? "" : request.description().trim(),
                request.avatar() == null || request.avatar().isBlank() ? "✦" : request.avatar(),
                request.modelProfileId() == null || request.modelProfileId().isBlank() ? null : request.modelProfileId(),
                request.systemPrompt().trim());
        return get(id);
    }

    public void delete(String id) { jdbc.update("DELETE FROM agents WHERE id = ?", id); }

    private AgentProfile map(ResultSet rs, int row) throws SQLException {
        return new AgentProfile(rs.getString("id"), rs.getString("name"), rs.getString("description"),
                rs.getString("avatar"), rs.getString("model_profile_id"), rs.getString("system_prompt"),
                rs.getString("created_at"), rs.getString("updated_at"));
    }
}
