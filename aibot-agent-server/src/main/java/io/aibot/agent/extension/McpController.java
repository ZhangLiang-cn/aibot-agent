package io.aibot.agent.extension;
import io.aibot.agent.security.LocalSecretCipher;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/mcp")
public class McpController {
    private final JdbcTemplate jdbc;
    private final LocalSecretCipher cipher;
    private final ObjectMapper mapper;
    private final BuiltinMcpTools builtin;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    public McpController(JdbcTemplate jdbc,LocalSecretCipher cipher,ObjectMapper mapper,BuiltinMcpTools builtin){this.jdbc=jdbc;this.cipher=cipher;this.mapper=mapper;this.builtin=builtin;}
    public record Connection(String name,String url,String token){}
    @GetMapping public List<Map<String,Object>> list(){
        List<Map<String,Object>> items=new ArrayList<>();
        items.add(Map.of("id","builtin","name","AIBOT 内置工具","url","本地运行 · 无需授权","builtin",true));
        items.addAll(jdbc.queryForList("SELECT id,name,url FROM mcp_connections ORDER BY name"));return items;
    }
    @PostMapping public Map<String,String> create(@RequestBody Connection input){
        if(input.name()==null||input.name().isBlank()||input.name().length()>100)throw bad("连接器名称不合法");
        endpoint(input.url());
        String id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO mcp_connections(id,name,url,secret) VALUES(?,?,?,?)",id,input.name(),input.url().trim(),cipher.encrypt(input.token()));
        return Map.of("id",id);
    }
    @DeleteMapping("/{id}") public Map<String,Boolean> delete(@PathVariable String id){jdbc.update("DELETE FROM mcp_connections WHERE id=?",id);return Map.of("success",true);}
    @PostMapping("/{id}/discover") public JsonNode discover(@PathVariable String id){
        if("builtin".equals(id))return mapper.valueToTree(builtin.list());
        return remote(id,"tools/list",Map.of());
    }
    public record ToolCall(String name,JsonNode arguments){}
    @PostMapping("/{id}/call") public JsonNode call(@PathVariable String id,@RequestBody ToolCall input){
        if(input.name()==null||input.name().isBlank()||input.arguments()==null||!input.arguments().isObject())throw bad("工具名称或参数不合法");
        if("builtin".equals(id))return mapper.valueToTree(builtin.call(input.name(),input.arguments()));
        return remote(id,"tools/call",Map.of("name",input.name(),"arguments",input.arguments()));
    }
    private JsonNode remote(String id,String method,Map<String,Object> params){
        var rows=jdbc.queryForList("SELECT url,secret FROM mcp_connections WHERE id=?",id);
        if(rows.isEmpty())throw bad("连接器不存在");
        URI uri=endpoint((String)rows.getFirst().get("url"));
        String token=cipher.decrypt((String)rows.getFirst().get("secret"));
        try{
            var init=send(uri,token,null,null,Map.of("jsonrpc","2.0","id",1,"method","initialize","params",Map.of("protocolVersion","2025-11-25","capabilities",Map.of(),"clientInfo",Map.of("name","AIBOT Agent","version","0.3.0"))));
            JsonNode data=parse(init,1);
            if(data.has("error"))throw bad("MCP 初始化被拒绝");
            String version=data.path("result").path("protocolVersion").asString("");
            if(!Set.of("2025-11-25","2025-06-18","2025-03-26").contains(version))throw bad("暂不支持该 MCP 协议版本");
            String session=init.headers().firstValue("Mcp-Session-Id").orElse(null);
            try{
                var notice=send(uri,token,session,version,Map.of("jsonrpc","2.0","method","notifications/initialized"));
                if(notice.statusCode()>=300)throw bad("MCP 初始化通知失败");
                var result=parse(send(uri,token,session,version,Map.of("jsonrpc","2.0","id",2,"method",method,"params",params)),2);
                if(result.has("error")||!result.has("result"))throw bad("MCP 工具请求失败");
                if("tools/list".equals(method)&&!result.path("result").path("tools").isArray())throw bad("无法获取 MCP 工具列表");
                return result.path("result");
            }finally{
                if(session!=null)try{var b=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).header("Mcp-Session-Id",session).header("MCP-Protocol-Version",version).DELETE();if(!token.isBlank())b.header("Authorization","Bearer "+token);http.send(b.build(),HttpResponse.BodyHandlers.discarding());}catch(Exception ignored){}
            }
        }catch(ResponseStatusException ex){throw ex;}
        catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"MCP 连接失败，请检查地址、权限及协议");}
    }
    private HttpResponse<String> send(URI uri,String token,String session,String version,Map<String,Object> body)throws Exception{
        var b=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header("Content-Type","application/json").header("Accept","application/json, text/event-stream");
        if(!token.isBlank())b.header("Authorization","Bearer "+token);
        if(session!=null)b.header("Mcp-Session-Id",session);
        if(version!=null)b.header("MCP-Protocol-Version",version);
        return http.send(b.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private JsonNode parse(HttpResponse<String> response,int id)throws Exception{
        if(response.statusCode()>=300)throw bad("MCP 服务返回 HTTP "+response.statusCode());
        String body=response.body();if(body.length()>2*1024*1024)throw bad("MCP 响应过大");
        if(response.headers().firstValue("Content-Type").orElse("").contains("text/event-stream")){
            for(String line:body.split("\\R"))if(line.startsWith("data:")){String value=line.substring(5).trim();if(value.isEmpty())continue;JsonNode node=mapper.readTree(value);if(node.path("id").asInt(-1)==id)return node;}
            throw bad("MCP 未返回对应响应");
        }
        JsonNode node=mapper.readTree(body);if(node.path("id").asInt(-1)!=id)throw bad("MCP 响应 ID 不匹配");return node;
    }
    static URI endpoint(String input){
        try{URI uri=URI.create(input.trim());if(uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null)throw new IllegalArgumentException();
            if("https".equals(uri.getScheme())||("http".equals(uri.getScheme())&&Set.of("localhost","127.0.0.1","[::1]").contains(uri.getHost())))return uri;
        }catch(Exception ignored){}
        throw bad("请使用 HTTPS 地址，或本机 HTTP MCP 服务");
    }
    private static ResponseStatusException bad(String msg){return new ResponseStatusException(HttpStatus.BAD_REQUEST,msg);}
}
