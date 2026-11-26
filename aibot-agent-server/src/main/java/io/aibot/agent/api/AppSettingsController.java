package io.aibot.agent.api;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/settings")
public class AppSettingsController {
    private final JdbcTemplate jdbc;
    public AppSettingsController(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public record ContextSettings(Integer contextMessages,Integer maxContextChars){}
    @GetMapping("/context") public Map<String,Integer> getContext(){
        return Map.of("contextMessages",value("context_messages",100),"maxContextChars",value("max_context_chars",80000));
    }
    @PutMapping("/context") public Map<String,Integer> saveContext(@RequestBody ContextSettings request){
        if(request.contextMessages()==null||request.contextMessages()<10||request.contextMessages()>300)throw bad("上下文消息数必须在 10 到 300 之间");
        if(request.maxContextChars()==null||request.maxContextChars()<10000||request.maxContextChars()>200000)throw bad("上下文字符上限必须在 10,000 到 200,000 之间");
        jdbc.update("INSERT INTO app_settings(key,value) VALUES('context_messages',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",String.valueOf(request.contextMessages()));
        jdbc.update("INSERT INTO app_settings(key,value) VALUES('max_context_chars',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value",String.valueOf(request.maxContextChars()));
        return getContext();
    }
    private int value(String key,int fallback){
        try{String value=jdbc.query("SELECT value FROM app_settings WHERE key=?",(rs,row)->rs.getString(1),key).stream().findFirst().orElse("");return Integer.parseInt(value);}
        catch(Exception ex){return fallback;}
    }
    private static ResponseStatusException bad(String value){return new ResponseStatusException(HttpStatus.BAD_REQUEST,value);}
}
