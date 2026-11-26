package io.aibot.agent.computer;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/computer")
public class ComputerUseController {
    private final ComputerUseService computer;
    public ComputerUseController(ComputerUseService computer) { this.computer = computer; }

    @GetMapping
    public Map<String, Object> status() { return computer.status(); }

    @PutMapping
    public Map<String, Object> update(@RequestBody ComputerUseService.PermissionRequest request) {
        return computer.updatePermission(request);
    }

    @PostMapping("/approvals/{id}")
    public Map<String, Boolean> approve(@PathVariable String id, @RequestBody ComputerUseService.ApprovalResponse request) {
        if (request == null || request.decision() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "授权决定不能为空");
        return Map.of("accepted", computer.respondApproval(id, request.decision()));
    }
}
