package io.aibot.agent.extension;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.zip.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class SkillArchive {
    static final int MAX_ARCHIVE=32*1024*1024, MAX_PACKAGE=16*1024*1024, MAX_FILES=500;
    record Result(byte[] zip,String instructions,String sha256,int files){}
    static Result download(HttpClient http,String repo,String commit,String skillPath)throws Exception{
        if(!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")||!commit.matches("[a-f0-9]{40}"))throw invalid("仓库版本不合法");
        URI url=URI.create("https://codeload.github.com/"+repo+"/zip/"+commit);
        var request=HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(90)).header("User-Agent","AIBOT-Agent/0.5").GET().build();
        var response=http.send(request,HttpResponse.BodyHandlers.ofInputStream());
        try(var stream=response.body()){
            if(response.statusCode()!=200)throw invalid("GitHub 完整包下载失败（HTTP "+response.statusCode()+"）");
            byte[] archive=stream.readNBytes(MAX_ARCHIVE+1);
            if(archive.length>MAX_ARCHIVE)throw invalid("仓库压缩包超过32 MB，请使用独立技能包");
            return select(archive,skillPath);
        }
    }
    static Result select(byte[] archive,String skillPath)throws Exception{
        if(!(skillPath.equals("SKILL.md")||skillPath.endsWith("/SKILL.md")))throw invalid("请选择 SKILL.md");
        String prefix=skillPath.substring(0,skillPath.length()-"SKILL.md".length());
        var bytes=new ByteArrayOutputStream();String instructions=null,root=null;int total=0,expanded=0,entries=0,count=0;
        Set<String> seen=new HashSet<>();
        try(var in=new ZipInputStream(new ByteArrayInputStream(archive));var out=new ZipOutputStream(bytes)){
            ZipEntry e;byte[] buffer=new byte[8192];
            while((e=in.getNextEntry())!=null){
                if(++entries>15000)throw invalid("仓库文件数量过多");
                String raw=e.getName();if(raw.startsWith("/")||raw.contains("\\")||raw.contains(":")||Arrays.asList(raw.split("/")).contains(".."))throw invalid("压缩包包含不安全路径");
                int slash=raw.indexOf('/');if(slash<0){if(e.isDirectory())continue;throw invalid("压缩包结构不合法");}
                String first=raw.substring(0,slash);if(root==null)root=first;else if(!root.equals(first))throw invalid("压缩包包含多个根目录");
                String path=raw.substring(slash+1);if(e.isDirectory())continue;
                boolean keep=path.startsWith(prefix);
                String relative=keep?path.substring(prefix.length()):"";
                // Preserve the repository license alongside selected skill if it is outside the skill folder.
                if(!keep&&!path.contains("/")&&path.toUpperCase(Locale.ROOT).startsWith("LICENSE")){keep=true;relative="repository-"+path;}
                if(keep){if(relative.isBlank()||!seen.add(relative.toLowerCase(Locale.ROOT))||++count>MAX_FILES)throw invalid("技能包存在重复路径或文件过多");out.putNextEntry(new ZipEntry(relative));}
                var text=path.equals(skillPath)?new ByteArrayOutputStream():null;
                int n;while((n=in.read(buffer))!=-1){
                    expanded+=n;if(expanded>128*1024*1024)throw invalid("仓库解压内容过大");
                    if(keep){total+=n;if(total>MAX_PACKAGE)throw invalid("技能包超过16 MB");out.write(buffer,0,n);}
                    if(text!=null){if(text.size()+n>120000)throw invalid("SKILL.md 超过限制");text.write(buffer,0,n);}
                }
                if(keep)out.closeEntry();
                if(text!=null)instructions=text.toString(StandardCharsets.UTF_8);
            }
        }
        if(instructions==null||instructions.isBlank())throw invalid("压缩包未包含所选 SKILL.md");
        byte[] data=bytes.toByteArray();
        return new Result(data,instructions,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)),count);
    }
    private static ResponseStatusException invalid(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
}
