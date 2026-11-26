package io.aibot.agent.extension;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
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

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String,String>> marketplaceError(ResponseStatusException error){
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",Objects.toString(error.getReason(),"商店请求失败")));
    }
    @GetMapping("/skills/featured") public List<Map<String,String>> featured(){
        return List.of(
            Map.of("id","anthropics/skills/skills/docx/SKILL.md","name","Word 文档处理","description","创建、编辑与排版 Word 文档","source","anthropics/skills"),
            Map.of("id","anthropics/skills/skills/xlsx/SKILL.md","name","Excel 表格处理","description","电子表格与数据分析","source","anthropics/skills"),
            Map.of("id","anthropics/skills/skills/pdf/SKILL.md","name","PDF 文档处理","description","PDF 提取、合并与处理","source","anthropics/skills"),
            Map.of("id","anthropics/skills/skills/pptx/SKILL.md","name","PPT 演示文稿","description","演示文稿制作与编辑","source","anthropics/skills"),
            Map.of("id","vercel-labs/skills/skills/find-skills/SKILL.md","name","技能发现","description","发现社区技能","source","vercel-labs/skills"));
    }
    @GetMapping("/skills/search") public Map<String,Object> searchSkills(@RequestParam(defaultValue="") String q){
        if(q.trim().length()<2)throw bad("搜索词至少需要 2 个字符");
        JsonNode root=getJson("https://api.github.com/search/repositories?q="+enc(q.trim()+" skills in:name,description,readme")+"&sort=stars&order=desc&per_page=20",true);
        return Map.of("items",repositories(root),"total",root.path("total_count").asInt(0),"source","GitHub");
    }
    @GetMapping("/skills/repo") public Map<String,Object> listRepoSkills(@RequestParam String fullName){
        Repo repo=repo(fullName);
        JsonNode tree=getJson("https://api.github.com/repos/"+repo.fullName()+"/git/trees/"+enc(repo.branch())+"?recursive=1",true);
        if(tree.path("truncated").asBoolean(false))throw bad("仓库文件过多，暂不能完整扫描");
        List<Map<String,Object>> items=new ArrayList<>();
        for(JsonNode node:tree.path("tree")){
            String path=node.path("path").asString("");
            if(node.path("type").asString("").equals("blob")&&(path.equals("SKILL.md")||path.endsWith("/SKILL.md"))&&items.size()<80){
                String folder=path.contains("/")?path.substring(0,path.lastIndexOf('/')):repo.fullName();
                String name=folder.substring(folder.lastIndexOf('/')+1);
                items.add(Map.of("id",repo.fullName()+"/"+path,"name",name,"path",path,"size",node.path("size").asLong(0),"url","https://github.com/"+repo.fullName()+"/blob/"+repo.branch()+"/"+path));
            }
        }
        return Map.of("items",items,"repository",repo.fullName(),"branch",repo.branch());
    }
    @Transactional
    @PostMapping("/skills/install") public Map<String,Object> installSkill(@RequestBody Map<String,String> body){
        String id=body.getOrDefault("id","").trim();
        int first=id.indexOf('/'),second=first<0?-1:id.indexOf('/',first+1);
        if(first<1||second<first+2)throw bad("技能来源标识不合法");
        String fullName=id.substring(0,second),path=id.substring(second+1);
        validateRepoPath(fullName,path);
        String origin="GitHub:"+id;
        var existing=jdbc.query("SELECT id,name FROM extensions WHERE kind='skill' AND source=?",(rs,row)->Map.of("id",rs.getString(1),"name",rs.getString(2)),origin);
        Repo repo=repo(fullName);
        String commit=getJson("https://api.github.com/repos/"+repo.fullName()+"/commits/"+enc(repo.branch()),true).path("sha").asString("");
        SkillArchive.Result archive;
        try{archive=SkillArchive.download(http,repo.fullName(),commit,path);}
        catch(ResponseStatusException ex){throw ex;}
        catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"完整技能包下载失败（"+ex.getClass().getSimpleName()+"），请检查 GitHub 下载地址或系统代理");}
        String instructions=archive.instructions();
        if(instructions.isBlank()||instructions.length()>100000)throw bad("SKILL.md 为空或超过 100 KB");
        String name=frontmatter(instructions,"name",path.substring(path.lastIndexOf('/')+1));
        String description=frontmatter(instructions,"description","来自 GitHub 的开源技能");
        String dbId=existing.isEmpty()?UUID.randomUUID().toString():String.valueOf(existing.getFirst().get("id"));
        jdbc.update("INSERT INTO extensions(id,kind,name,description,instructions,source) VALUES(?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,description=excluded.description,instructions=excluded.instructions",dbId,"skill",name,description,instructions,origin);
        jdbc.update("INSERT INTO extension_packages(extension_id,commit_sha,sha256,file_count,archive) VALUES(?,?,?,?,?) ON CONFLICT(extension_id) DO UPDATE SET commit_sha=excluded.commit_sha,sha256=excluded.sha256,file_count=excluded.file_count,archive=excluded.archive",dbId,commit,archive.sha256(),archive.files(),archive.zip());
        return Map.of("installed",true,"id",dbId,"name",name,"source",fullName,"commit",commit,"files",archive.files(),"sha256",archive.sha256(),"notice","完整技能目录已保存。脚本不会自动运行，运行环境尚需授权与配置。");
    }

    @GetMapping("/experts/search") public Map<String,Object> searchExperts(@RequestParam(defaultValue="") String q){
        if(q.trim().length()<2)throw bad("搜索词至少需要 2 个字符");
        JsonNode root=getJson("https://api.github.com/search/repositories?q="+enc(q.trim()+" WorkBuddy expert in:name,description,readme")+"&sort=stars&order=desc&per_page=20",true);
        return Map.of("items",repositories(root),"total",root.path("total_count").asInt(0),"source","GitHub");
    }
    @GetMapping("/experts/repo") public Map<String,Object> listRepoExperts(@RequestParam String fullName){
        Repo repo=repo(fullName);
        JsonNode tree=getJson("https://api.github.com/repos/"+repo.fullName()+"/git/trees/"+enc(repo.branch())+"?recursive=1",true);
        if(tree.path("truncated").asBoolean(false))throw bad("仓库文件过多，暂不能完整扫描");
        Set<String> paths=new HashSet<>();
        for(JsonNode node:tree.path("tree"))if(node.path("type").asString("").equals("blob"))paths.add(node.path("path").asString(""));
        List<Map<String,Object>> items=new ArrayList<>();
        for(String pluginPath:paths.stream().filter(x->x.equals("plugin.json")||x.endsWith("/plugin.json")).limit(20).toList()){
            try{
                JsonNode meta=mapper.readTree(getRepoText(repo,pluginPath));
                String agentName=meta.path("agentName").asString("");
                if(agentName.isBlank())continue;
                String dir=pluginPath.contains("/")?pluginPath.substring(0,pluginPath.lastIndexOf('/')+1):"";
                String agentPath=dir+"agents/"+agentName+".md";
                if(!paths.contains(agentPath))continue;
                String name=localized(meta.path("displayName"),meta.path("name").asString(agentName));
                String description=localized(meta.path("displayDescription"),meta.path("description").asString("WorkBuddy 专家"));
                items.add(Map.of("repo",repo.fullName(),"pluginPath",pluginPath,"agentPath",agentPath,"name",name,"description",description,
                    "id",repo.fullName()+"/"+pluginPath,"url","https://github.com/"+repo.fullName()+"/blob/"+repo.branch()+"/"+pluginPath));
            }catch(Exception ignored){}
        }
        return Map.of("items",items,"repository",repo.fullName(),"branch",repo.branch());
    }
    @PostMapping("/experts/install") public Map<String,Object> installExpert(@RequestBody Map<String,String> body){
        String fullName=body.getOrDefault("repo","").trim(),pluginPath=body.getOrDefault("pluginPath","").trim(),agentPath=body.getOrDefault("agentPath","").trim();
        validateRepoPath(fullName,pluginPath);validateRepoPath(fullName,agentPath);
        if(!(pluginPath.equals("plugin.json")||pluginPath.endsWith("/plugin.json"))||!agentPath.endsWith(".md")||!(agentPath.startsWith("agents/")||agentPath.contains("/agents/")))throw bad("专家包文件路径不合法");
        Repo repo=repo(fullName);
        try{
            JsonNode meta=mapper.readTree(getRepoText(repo,pluginPath));
            String agentName=meta.path("agentName").asString("");
            String directory=pluginPath.contains("/")?pluginPath.substring(0,pluginPath.lastIndexOf('/')+1):"";
            if(!agentPath.equals(directory+"agents/"+agentName+".md"))throw bad("专家角色文件与清单不一致");
            String instructions=getRepoText(repo,agentPath);
            if(agentName.isBlank()||instructions.isBlank()||instructions.length()>100000)throw bad("专家角色文件缺失或过大");
            String name=localized(meta.path("displayName"),meta.path("name").asString(agentName));
            String description=localized(meta.path("displayDescription"),meta.path("description").asString("GitHub WorkBuddy 专家"));
            String source="GitHub Expert:"+fullName+"/"+pluginPath;
            var existing=jdbc.query("SELECT id FROM extensions WHERE kind='expert' AND source=?",(rs,row)->rs.getString(1),source);
            if(!existing.isEmpty())return Map.of("installed",true,"alreadyInstalled",true,"id",existing.getFirst());
            String id=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO extensions(id,kind,name,description,instructions,source) VALUES(?,?,?,?,?,?)",id,"expert",name,description,instructions,source);
            return Map.of("installed",true,"id",id,"name",name,"notice","已安装专家角色文本；不会执行仓库中的脚本或依赖。");
        }catch(ResponseStatusException ex){throw ex;}
        catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"专家包读取失败，请检查仓库内容");}
    }

    @GetMapping("/mcp/search") public JsonNode searchMcp(@RequestParam(defaultValue="") String q){
        if(q.trim().length()<3)throw bad("MCP 搜索词至少需要 3 个字符");
        return getJson("https://registry.modelcontextprotocol.io/v0.1/servers?search="+enc(q.trim())+"&version=latest&limit=30",false);
    }
    @PostMapping("/mcp/install") public Map<String,Object> installMcp(@RequestBody Map<String,String> body){
        String name=body.getOrDefault("name","").trim();
        if(name.isBlank()||name.length()>200)throw bad("MCP 服务名称不合法");
        String version=body.getOrDefault("version","latest").trim();
        JsonNode detail=getJson("https://registry.modelcontextprotocol.io/v0.1/servers/"+enc(name)+"/versions/"+enc(version),false);
        JsonNode server=detail.path("server");
        String status=detail.path("_meta").path("io.modelcontextprotocol.registry/official").path("status").asString("active");
        if(!"active".equals(status))throw bad("该 MCP 服务已停用或弃用，不能直接安装");
        String title=server.path("title").asString(server.path("name").asString(name));
        String url="";
        for(JsonNode remote:server.path("remotes")){
            String type=remote.path("type").asString(""),candidate=remote.path("url").asString("");
            if("streamable-http".equals(type)&&candidate.startsWith("https://")&&!candidate.contains("{")){url=candidate;break;}
        }
        if(url.isBlank())throw bad("该服务只提供本地安装包或需要配置变量，当前版本暂不能一键添加");
        URI endpoint=McpController.endpoint(url);
        String id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO mcp_connections(id,name,url,secret) VALUES(?,?,?,?)",id,title,endpoint.toString(),cipher.encrypt(""));
        return Map.of("installed",true,"id",id,"name",title,"url",endpoint.toString(),"notice","已添加远程连接；若服务要求鉴权，请在连接器配置中补充密钥。");
    }

    private record Repo(String fullName,String branch){}
    private Repo repo(String fullName){
        if(fullName==null||!fullName.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))throw bad("GitHub 仓库名称不合法");
        JsonNode meta=getJson("https://api.github.com/repos/"+fullName,true);
        String branch=meta.path("default_branch").asString("main");
        return new Repo(fullName,branch);
    }
    private List<Map<String,Object>> repositories(JsonNode root){
        List<Map<String,Object>> out=new ArrayList<>();
        for(JsonNode item:root.path("items")){
            Map<String,Object> row=new LinkedHashMap<>();
            row.put("fullName",item.path("full_name").asString(""));
            row.put("name",item.path("name").asString(""));
            row.put("description",item.path("description").asString("未提供仓库说明"));
            row.put("stars",item.path("stargazers_count").asInt(0));
            row.put("defaultBranch",item.path("default_branch").asString("main"));
            row.put("url",item.path("html_url").asString(""));
            out.add(row);
        }
        return out;
    }
    private JsonNode getJson(String url,boolean github){
        try{
            HttpRequest.Builder builder=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
                .header("Accept",github?"application/vnd.github+json":"application/json")
                .header("User-Agent","AIBOT-Agent/0.4").GET();
            if(github)builder.header("X-GitHub-Api-Version","2022-11-28");
            HttpResponse<String> response=http.send(builder.build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if(response.statusCode()<200||response.statusCode()>=300)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,(github?"GitHub":"MCP Registry")+" 返回 HTTP "+response.statusCode());
            if(response.body().length()>12*1024*1024)throw bad("商店响应过大");
            return mapper.readTree(response.body());
        }catch(ResponseStatusException ex){throw ex;}
        catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,(github?"GitHub":"MCP Registry")+" 网络请求失败（"+ex.getClass().getSimpleName()+"），请检查网络或系统代理");}
    }
    private String getRepoText(Repo repo,String path){
        try{return getText(rawUrl(repo,path));}
        catch(ResponseStatusException first){
            try{
                String safe=String.join("/",Arrays.stream(path.split("/")).map(MarketplaceController::pathSegment).toList());
                JsonNode file=getJson("https://api.github.com/repos/"+repo.fullName()+"/contents/"+safe+"?ref="+enc(repo.branch()),true);
                if(!"base64".equals(file.path("encoding").asString("")))throw bad("GitHub 文件未提供 Base64 内容");
                byte[] bytes=Base64.getMimeDecoder().decode(file.path("content").asString(""));
                if(bytes.length>120000)throw bad("文件内容超过限制");
                return new String(bytes,StandardCharsets.UTF_8);
            }catch(Exception second){
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"GitHub 原始文件与 Contents API 均读取失败："+Objects.toString(first.getReason(),"原始地址不可达")+"；"+(second instanceof ResponseStatusException r?Objects.toString(r.getReason(),"API 不可达"):"内容解析失败"));
            }
        }
    }
    private String getText(String url){
        try{
            HttpRequest request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("Accept","text/plain").header("User-Agent","AIBOT-Agent/0.4").GET().build();
            HttpResponse<String> response=http.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if(response.statusCode()<200||response.statusCode()>=300)throw bad("GitHub 文件读取失败（HTTP "+response.statusCode()+"）");
            if(response.body().length()>120000)throw bad("文件内容超过限制");
            return response.body();
        }catch(ResponseStatusException ex){throw ex;}
        catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"GitHub 原始文件读取失败（"+ex.getClass().getSimpleName()+"）");}
    }
    private static String rawUrl(Repo repo,String path){
        String safe=String.join("/",Arrays.stream(path.split("/")).map(MarketplaceController::pathSegment).toList());
        return "https://raw.githubusercontent.com/"+repo.fullName()+"/"+enc(repo.branch())+"/"+safe;
    }
    private static void validateRepoPath(String fullName,String path){
        if(fullName==null||!fullName.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")||path==null||path.isBlank()||path.startsWith("/")||path.contains("\\")||Arrays.asList(path.split("/")).contains(".."))throw bad("GitHub 文件路径不合法");
    }
    private static String localized(JsonNode node,String fallback){return node.isString()?node.asString(fallback):node.path("zh").asString(node.path("en").asString(fallback));}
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
    private static String pathSegment(String value){return enc(value).replace("+","%20");}
    private static String enc(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    private static ResponseStatusException bad(String value){return new ResponseStatusException(HttpStatus.BAD_REQUEST,value);}
}
