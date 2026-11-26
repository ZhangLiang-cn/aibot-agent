package io.aibot.agent.agent;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agents")
public class AgentProfileController {
    private final AgentProfileService service;

    public AgentProfileController(AgentProfileService service) { this.service = service; }

    @GetMapping
    public List<AgentProfile> list() { return service.list(); }

    @PostMapping
    public AgentProfile create(@RequestBody AgentProfileRequest request) { return service.save(request); }

    @PutMapping("/{id}")
    public AgentProfile update(@PathVariable String id, @RequestBody AgentProfileRequest request) {
        return service.save(new AgentProfileRequest(id, request.name(), request.description(),
                request.avatar(), request.modelProfileId(), request.systemPrompt()));
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable String id) {
        service.delete(id);
        return Map.of("success", true);
    }
}
