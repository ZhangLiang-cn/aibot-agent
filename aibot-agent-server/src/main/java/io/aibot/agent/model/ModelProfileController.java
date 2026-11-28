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

    public record DiscoveryRequest(String id,String baseUrl,String apiKey){}
    @PostMapping("/discover")
    public Map<String,Object> discover(@RequestBody DiscoveryRequest request){
        String key=request.apiKey();
        if((key==null||key.isBlank())&&request.id()!=null&&!request.id().isBlank()){
            ModelProfile existing=service.get(request.id());
            // Stored credentials must not be forwarded to a changed endpoint.
            if(!existing.baseUrl().equals(request.baseUrl()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"地址已变化，请重新填写 API 密钥");
            key=existing.apiKey();
        }
        return Map.of("models",connectionTester.discover(request.baseUrl(),key));
    }
    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable String id) {
        try {
            Map<String, Object> result = new java.util.HashMap<>(connectionTester.test(service.get(id)));
            service.recordHealth(id, "AVAILABLE", "");
            result.put("healthStatus", "AVAILABLE");
            return result;
        } catch (Exception exception) {
            String message = ModelErrorTranslator.toUserMessage(exception);
            service.recordHealth(id, ModelErrorTranslator.healthCode(exception), message);
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY, message);
        }
    }
}
