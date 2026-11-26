package io.aibot.agent.memory;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/memories")
public class MemoryController {
    private final JdbcTemplate jdbc;
    public MemoryController(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public record MemoryRequest(String title,String content,String category,String source){}
    @GetMapping public List<Map<String,Object>> list(@RequestParam(defaultValue="") String q){
        String term=q==null?"":q.trim().toLowerCase(Locale.ROOT);
        return jdbc.queryForList("""
            SELECT id,title,content,category,source,created_at,updated_at
            FROM memories WHERE (?='' OR lower(title) LIKE ? OR lower(content) LIKE ?)
            ORDER BY updated_at DESC LIMIT 500
            """,term,"%"+term+"%","%"+term+"%");
    }
    @PostMapping public Map<String,Object> create(@RequestBody MemoryRequest request){return save(null,request);}
    @PutMapping("/{id}") public Map<String,Object> update(@PathVariable String id,@RequestBody MemoryRequest request){return save(id,request);}
    @DeleteMapping("/{id}") public Map<String,Boolean> delete(@PathVariable String id){
        if(jdbc.update("DELETE FROM memories WHERE id=?",id)==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"记忆不存在");
        return Map.of("success",true);
    }
    private Map<String,Object> save(String id,MemoryRequest request){
        if(request.title()==null||request.title().isBlank()||request.title().length()>120)throw bad("标题不能为空且不能超过 120 个字符");
        if(request.content()==null||request.content().isBlank()||request.content().length()>20000)throw bad("记忆内容不能为空且不能超过 20,000 个字符");
        String key=id==null||id.isBlank()?UUID.randomUUID().toString():id;
        jdbc.update("""
            INSERT INTO memories(id,title,content,category,source,created_at,updated_at)
            VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            ON CONFLICT(id) DO UPDATE SET title=excluded.title,content=excluded.content,
              category=excluded.category,source=excluded.source,updated_at=CURRENT_TIMESTAMP
            """,key,request.title().trim(),request.content().trim(),
            request.category()==null||request.category().isBlank()?"个人记忆":request.category().trim(),
            request.source()==null||request.source().isBlank()?"手动保存":request.source().trim());
        return jdbc.queryForMap("SELECT id,title,content,category,source,created_at,updated_at FROM memories WHERE id=?",key);
    }
    private static ResponseStatusException bad(String value){return new ResponseStatusException(HttpStatus.BAD_REQUEST,value);}
}
