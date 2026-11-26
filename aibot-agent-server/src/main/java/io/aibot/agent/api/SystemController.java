package io.aibot.agent.api;

import io.aibot.agent.api.dto.SystemStatusResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
public class SystemController {
    @Value("${aibot.product.version:0.5.1}")
    private String version = "0.5.1";
    @GetMapping("/status")
    public SystemStatusResponse status() {
        return new SystemStatusResponse("AIBOT Agent", version, "运行正常", Runtime.version().feature());
    }
}
