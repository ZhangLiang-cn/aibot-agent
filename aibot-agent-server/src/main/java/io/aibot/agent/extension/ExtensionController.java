package io.aibot.agent.extension;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipInputStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/extensions")
public class ExtensionController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public ExtensionController(JdbcTemplate jdbc,ObjectMapper mapper){this.jdbc=jdbc;this.mapper=mapper;}
    private void seed(String id,String kind,String name,String description,String instructions){
        jdbc.update("INSERT OR IGNORE INTO extensions(id,kind,name,description,instructions,source) VALUES(?,?,?,?,?,?)",id,kind,name,description,instructions,"内置");
    }
    @GetMapping public List<Map<String,Object>> list(){
        seed("skill-writing","skill","写作润色","公文、邮件、报告","确认对象、文体与用途，保留事实，输出完整正文。");
        seed("skill-meeting","skill","会议纪要","决策与行动项","从材料提取议题、决定、负责人、截止时间；缺失信息标记待确认。");
        seed("skill-data","skill","数据分析","指标与数据质量","检查单位、缺失值与统计口径，基于实际数据分析，不虚构结果。");
        seed("skill-code","skill","代码审查","缺陷与测试","按严重程度给出可复现问题、修复方案及测试。");
        seed("skill-translate","skill","专业翻译","中英文技术文档","保持语义、格式及术语一致。");
        seed("skill-summary","skill","资料摘要","主要观点与证据","提取核心结论和数据，标记来源与不确定性。");
        seed("skill-resume","skill","简历优化","项目经历与职责","仅使用真实经历，突出职责、行动、结果。");
        seed("skill-plan","skill","项目计划","任务拆解与里程碑","明确范围、依赖、资源、验收与风险。");
        seed("skill-research","skill","研究分析","研究问题与证据","区分证据和假设，无检索工具时不得声称已联网核实。");
        seed("skill-requirements","skill","需求分析","业务需求与验收","梳理角色、场景、流程、规则、异常、验收。");
        seed("skill-test","skill","测试用例","正常、异常与边界","列出测试输入、步骤及预期，覆盖权限与回归。");
        seed("skill-document","skill","文档大纲","结构化文稿","输出标题、正文与表格文本，不声称已生成文件。");
        seed("expert-project","expert","项目经理","项目交付与风险","你是项目交付专家，明确目标、资源、风险、沟通与验收。");
        seed("expert-architect","expert","软件架构师","系统设计与评审","你是软件架构师，关注模块边界、安全和可维护性。");
        seed("expert-analyst","expert","数据分析师","指标和数据分析","你是数据分析师，明确证据、口径与假设。");
        seed("expert-editor","expert","文档编辑","写作与审校","你是专业文档编辑，确保逻辑、事实与文体匹配。");
        seed("expert-researcher","expert","研究助理","研究设计与资料","你是研究助理，关注证据质量及不确定性。");
        seed("expert-qa","expert","质量工程师","测试与缺陷管理","你是质量工程师，重视可复现性、风险分级与回归。");
        return jdbc.queryForList("SELECT e.*,p.commit_sha,p.sha256,p.file_count FROM extensions e LEFT JOIN extension_packages p ON e.id=p.extension_id ORDER BY e.kind,e.source,e.name");
    }
    @PostMapping("/import") public Map<String,Object> upload(@RequestParam("file") MultipartFile file,@RequestParam("kind") String kind){
        if(!Set.of("skill","expert").contains(kind))throw bad("不支持的扩展类型");
        if(file.isEmpty()||file.getSize()>10*1024*1024)throw bad("请选择不超过 10 MB 的 ZIP 文件");
        try{
            var docs=readZip(file.getInputStream());
            String name,description,instructions;
            if(kind.equals("skill")){
                var paths=docs.keySet().stream().filter(x->x.equals("SKILL.md")||x.endsWith("/SKILL.md")).toList();
                if(paths.size()!=1)throw bad("每次只支持一个包含 SKILL.md 的技能");
                instructions=docs.get(paths.getFirst());
                name=field(instructions,"name",file.getOriginalFilename());
                description=field(instructions,"description","本地文本技能");
            }else{
                var paths=docs.keySet().stream().filter(x->x.equals("plugin.json")||x.endsWith("/plugin.json")).toList();
                if(paths.size()!=1)throw bad("专家包需包含唯一 plugin.json");
                var meta=mapper.readTree(docs.get(paths.getFirst()));
                if("team".equals(meta.path("expertType").asString("")))throw bad("暂不支持专家团");
                name=localized(meta.path("displayName"),meta.path("name").asString("本地专家"));
                description=localized(meta.path("displayDescription"),meta.path("description").asString("本地专家"));
                String agent=meta.path("agentName").asString("");
                var agents=docs.keySet().stream().filter(x->x.equals("agents/"+agent+".md")||x.endsWith("/agents/"+agent+".md")).toList();
                if(agent.isBlank()||agents.size()!=1)throw bad("未找到唯一的专家角色文件");
                instructions=docs.get(agents.getFirst());
            }
            if(name==null||name.isBlank()||name.length()>150||instructions.isBlank()||instructions.length()>100000)throw bad("名称或指令长度不合法");
            String id=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO extensions(id,kind,name,description,instructions,source) VALUES(?,?,?,?,?,?)",id,kind,name,description.substring(0,Math.min(500,description.length())),instructions,"本地导入");
            return Map.of("id",id,"name",name);
        }catch(ResponseStatusException ex){throw ex;}catch(Exception ex){throw bad("ZIP 文件解析失败，请检查格式");}
    }
    @GetMapping("/{id}/package") public ResponseEntity<byte[]> downloadPackage(@PathVariable String id){
        var rows=jdbc.query("SELECT archive FROM extension_packages WHERE extension_id=?",(rs,row)->rs.getBytes(1),id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"该扩展没有完整包");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).header("Content-Disposition","attachment; filename=\"skill-"+id+".zip\"").header("X-Content-Type-Options","nosniff").body(rows.getFirst());
    }
    @Transactional
    @DeleteMapping("/{id}") public Map<String,Boolean> delete(@PathVariable String id){
        if(jdbc.update("DELETE FROM extensions WHERE id=? AND (source='本地导入' OR source LIKE 'GitHub:%' OR source LIKE 'GitHub Expert:%' OR source LIKE 'skills.sh:%')",id)==0)throw bad("只能卸载本地导入或从商店安装的扩展");
        jdbc.update("DELETE FROM extension_packages WHERE extension_id=?",id);
        return Map.of("success",true);
    }
    static Map<String,String> readZip(InputStream input)throws IOException{
        Map<String,String> result=new LinkedHashMap<>();int entries=0,total=0;
        try(ZipInputStream zip=new ZipInputStream(input,StandardCharsets.UTF_8)){
            java.util.zip.ZipEntry entry;
            while((entry=zip.getNextEntry())!=null){
                if(++entries>200)throw bad("压缩包文件过多");
                String path=entry.getName().replace('\\','/');
                if(path.startsWith("/")||path.contains(":")||Arrays.asList(path.split("/")).contains(".."))throw bad("不安全的压缩路径");
                if(entry.isDirectory())continue;
                boolean keep=path.endsWith(".md")||path.endsWith("plugin.json");
                ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
                while((n=zip.read(buffer))!=-1){
                    total+=n;if(total>20*1024*1024)throw bad("解压内容超过限制");
                    if(keep){if(out.size()+n>512*1024)throw bad("文本文件过大");out.write(buffer,0,n);}
                }
                if(keep&&result.putIfAbsent(path,out.toString(StandardCharsets.UTF_8))!=null)throw bad("重复路径");
            }
        }
        return result;
    }
    private static String field(String text,String key,String fallback){
        if(text.startsWith("---")){String[] parts=text.split("(?m)^---\\s*$",3);if(parts.length>=3)for(String line:parts[1].split("\\R"))if(line.startsWith(key+":")){String v=line.substring(key.length()+1).trim();if(!v.isBlank())return v;}}
        return fallback==null?"本地技能":fallback;
    }
    private static String localized(JsonNode node,String fallback){return node.isString()?node.asString(fallback):node.path("zh").asString(node.path("en").asString(fallback));}
    private static ResponseStatusException bad(String msg){return new ResponseStatusException(HttpStatus.BAD_REQUEST,msg);}
}
