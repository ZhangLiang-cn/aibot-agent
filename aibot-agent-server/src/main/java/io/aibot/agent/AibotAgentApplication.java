package io.aibot.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
public class AibotAgentApplication {
    public static void main(String[] args) throws Exception {
        String configured = System.getenv("AIBOT_DATA_DIR");
        Path dataDirectory = configured == null || configured.isBlank()
                ? Path.of(System.getProperty("user.home"), ".aibot-agent")
                : Path.of(configured);
        Files.createDirectories(dataDirectory);
        SpringApplication.run(AibotAgentApplication.class, args);
    }
}
