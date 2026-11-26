package io.aibot.agent.api;

import io.aibot.agent.api.dto.SystemStatusResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
public class SystemController {
    @GetMapping("/status")
    public SystemStatusResponse status() {
        return new SystemStatusResponse("AIBOT Agent", "0.3.0", "运行正常", Runtime.version().feature());
    }
}
