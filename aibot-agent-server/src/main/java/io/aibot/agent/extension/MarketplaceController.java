package io.aibot.agent.extension;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import io.aibot.agent.security.LocalSecretCipher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/marketplace")
public class MarketplaceController {
    private final JdbcTemplate jdbc;
    private final LocalSecretCipher cipher;
    private final ObjectMapper mapper;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    public MarketplaceController(JdbcTemplate jdbc,LocalSecretCipher cipher,ObjectMapper mapper){this.jdbc=jdbc;this.cipher=cipher;this.mapper=mapper;}

    @GetMapping("/skills/search") public JsonNode searchSkills(@RequestParam(defaultValue="") String q){
        if(q.trim().length()<2)throw bad("搜索词至少需要 2 个字符");
        return getJson("https://www.skills.sh/api/v1/skills/search?q="+enc(q.trim())+"&limit=30");
    }
    @PostMapping("/skills/install") public Map<String,Object> installSkill(@RequestBody Map<String,String> body){
        String id=body.getOrDefault("id","").trim();
        String[] parts=id.split("/");
        if(parts.length!=3||!parts[0].matches("[A-Za-z0-9_.-]+")||!parts[1].matches("[A-Za-z0-9_.-]+")||!parts[2].matches("[A-Za-z0-9_.-]+"))throw bad("技能来源标识不合法");
        String source=parts[0]+"/"+parts[1],slug=parts[2],origin="skills.sh:"+id;
        var existing=jdbc.query("SELECT id,name FROM extensions WHERE kind='skill' AND source=?",(rs,row)->Map.of("id",rs.getString(1),"name",rs.getString(2)),origin);
        if(!existing.isEmpty())return Map.of("installed",true,"alreadyInstalled",true,"id",existing.getFirst().get("id"),"name",existing.getFirst().get("name"));
        JsonNode detail=getJson("https://www.skills.sh/api/v1/skills/"+encPath(source)+"/"+enc(slug));
        JsonNode files=detail.path("files");
        String instructions="",filePath="";
        if(files.isArray())for(JsonNode file:files){
            String path=file.path("path").asString("");
            if(path.equals("SKILL.md")||path.endsWith("/SKILL.md")){instructions=file.path("contents").asString("");filePath=path;break;}
        }
        if(instructions.isBlank())throw bad("开源技能没有提供 SKILL.md，暂不能安装");
        if(instructions.length()>100000)throw bad("技能指令文件超过 100 KB");
        String name=frontmatter(instructions,"name",slug),description=frontmatter(instructions,"description","来自 skills.sh 的开源技能");
        String dbId=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO extensions(id,kind,name,description,instructions,source) VALUES(?,?,?,?,?,?)",dbId,"skill",name,description,instructions,origin);
        return Map.of("installed",true,"id",dbId,"name",name,"source",source,"skillFile",filePath,
            "notice","仅安装 SKILL.md 文本；包内脚本、依赖和可执行文件不会下载或运行。");
    }
    @GetMapping("/mcp/search") public JsonNode searchMcp(@RequestParam(defaultValue="") String q){
        if(q.trim().length()<3)throw bad("MCP 搜索词至少需要 3 个字符");
        return getJson("https://registry.modelcontextprotocol.io/v0.1/servers?search="+enc(q.trim())+"&version=latest&limit=30");
    }
    @PostMapping("/mcp/install") public Map<String,Object> installMcp(@RequestBody Map<String,String> body){
        String name=body.getOrDefault("name","").trim();
        if(name.isBlank()||name.length()>200)throw bad("MCP 服务名称不合法");
        String version=body.getOrDefault("version","latest").trim();
        JsonNode detail=getJson("https://registry.modelcontextprotocol.io/v0.1/servers/"+enc(name)+"/versions/"+enc(version));
        JsonNode server=detail.path("server");
        String status=detail.path("_meta").path("io.modelcontextprotocol.registry/official").path("status").asString("active");
        if(!"active".equals(status))throw bad("该 MCP 服务已停用或弃用，不能直接安装");
        String title=server.path("title").asString(server.path("name").asString(name));
        JsonNode remotes=server.path("remotes");
        String url="";
        if(remotes.isArray())for(JsonNode remote:remotes){
            String type=remote.path("type").asString("");
            String candidate=remote.path("url").asString("");
            if(("streamable-http".equals(type)||"sse".equals(type))&&!candidate.contains("{")&&candidate.startsWith("https://")){url=candidate;break;}
        }
        if(url.isBlank())throw bad("该服务只提供本地安装包或需要配置变量。当前版本暂不自动安装这类 MCP，请查看项目说明。");
        URI endpoint=McpController.endpoint(url);
        String id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO mcp_connections(id,name,url,secret) VALUES(?,?,?,?)",id,title,endpoint.toString(),cipher.encrypt(""));
        return Map.of("installed",true,"id",id,"name",title,"url",endpoint.toString(),
            "notice","已添加远程连接。若服务要求鉴权，请到连接器设置中补充密钥。");
    }
    private JsonNode getJson(String url){
        try{
            HttpRequest request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
                .header("Accept","application/json").header("User-Agent","AIBOT-Agent/0.4").GET().build();
            HttpResponse<String> response=http.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if(response.statusCode()<200||response.statusCode()>=300)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"开源商店返回 HTTP "+response.statusCode());
            if(response.body().length()>8*1024*1024)throw bad("商店响应过大");
            return mapper.readTree(response.body());
        }catch(ResponseStatusException ex){throw ex;}
        catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"开源商店暂时无法连接，请检查网络后重试");}
    }
    private static String frontmatter(String md,String key,String fallback){
        if(!md.startsWith("---"))return fallback;
        String[] blocks=md.split("(?m)^---\\s*$",3);
        if(blocks.length<3)return fallback;
        for(String line:blocks[1].split("\\R"))if(line.startsWith(key+":")){
            String value=line.substring(key.length()+1).trim().replaceAll("^[\\\"']|[\\\"']$","");
            if(!value.isBlank())return value.length()>500?value.substring(0,500):value;
        }
        return fallback;
    }
    private static String enc(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    private static String encPath(String value){return String.join("/",Arrays.stream(value.split("/")).map(MarketplaceController::enc).toList());}
    private static ResponseStatusException bad(String value){return new ResponseStatusException(HttpStatus.BAD_REQUEST,value);}
}
