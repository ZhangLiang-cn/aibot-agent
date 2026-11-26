package io.aibot.agent.extension;
import java.util.*;
import java.time.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Component
public class BuiltinMcpTools {
    private final ObjectMapper mapper;
    public BuiltinMcpTools(ObjectMapper mapper){this.mapper=mapper;}
    private Map<String,Object> tool(String name,String desc,String field){
        Map<String,Object> schema=field.isEmpty()?Map.of("type","object","properties",Map.of()):Map.of("type","object","properties",Map.of(field,Map.of("type","string")),"required",List.of(field));
        return Map.of("name",name,"description",desc,"inputSchema",schema);
    }
    public Map<String,Object> list(){return Map.of("tools",List.of(
        tool("text_stats","计算输入文字的字符、行数、UTF-8 字节数","text"),
        tool("format_json","验证 JSON 文本并格式化","text"),
        tool("sha256","计算输入文本的 SHA-256 摘要","text"),
        tool("current_time","返回本机时间与时区","")
    ));}
    public Map<String,Object> call(String name,JsonNode arguments){
        String text=arguments==null?"":arguments.path("text").asString("");
        if(text.length()>100000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"输入文本过长");
        if(!"current_time".equals(name)&&(arguments==null||!arguments.path("text").isString()))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请提供 text 字段");
        try{
            String result=switch(name){
                case "text_stats" -> "字符数："+text.codePointCount(0,text.length())+"\n行数："+(text.isEmpty()?0:text.split("\\R",-1).length)+"\nUTF-8 字节数："+text.getBytes(StandardCharsets.UTF_8).length;
                case "format_json" -> mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapper.readTree(text));
                case "sha256" -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
                case "current_time" -> ZonedDateTime.now().toString();
                default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"内置工具不存在");
            };
            return Map.of("content",List.of(Map.of("type","text","text",result)),"isError",false);
        }catch(ResponseStatusException ex){throw ex;}catch(Exception ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"输入格式不正确或工具执行失败");}
    }
}
