package io.aibot.agent.model;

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
@RequestMapping("/api/v1/models")
public class ModelProfileController {
    private final ModelProfileService service;
    private final ModelConnectionTester connectionTester;

    public ModelProfileController(ModelProfileService service, ModelConnectionTester connectionTester) {
        this.service = service;
        this.connectionTester = connectionTester;
    }

    @GetMapping
    public List<ModelProfileView> list() { return service.list(); }

    @PostMapping
    public ModelProfileView create(@RequestBody ModelProfileRequest request) { return service.save(request); }

    @PutMapping("/{id}")
    public ModelProfileView update(@PathVariable String id, @RequestBody ModelProfileRequest request) {
        return service.save(new ModelProfileRequest(id, request.name(), request.provider(), request.baseUrl(),
                request.model(), request.apiKey(), request.temperature(), request.maxTokens(), request.enabled()));
    }

    @DeleteMapping("/{id}")
    public Map<String, Boolean> delete(@PathVariable String id) {
        service.delete(id);
        return Map.of("success", true);
    }

    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable String id) { return connectionTester.test(service.get(id)); }
}
