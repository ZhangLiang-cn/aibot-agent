package io.aibot.agent.chat;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/conversations")
public class ConversationController {
    private final ChatService chatService;

    public ConversationController(ChatService chatService) { this.chatService = chatService; }

    @GetMapping
    public List<ConversationView> list(@RequestParam(defaultValue = "30") int limit) {
        return chatService.listConversations(Math.min(Math.max(limit, 1), 100));
    }

    @GetMapping("/{id}/messages")
    public List<ChatMessageView> messages(@PathVariable String id) {
        return chatService.listMessages(id);
    }
}
