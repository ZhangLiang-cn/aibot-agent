package io.aibot.agent.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/library")
public class LibraryController {
    private final JdbcTemplate jdbc;
    private final Path directory;
    public LibraryController(JdbcTemplate jdbc,@Value("${aibot.data-dir}") String dataDirectory) throws IOException {
        this.jdbc=jdbc;
        this.directory=Path.of(dataDirectory).toAbsolutePath().normalize().resolve("library");
        Files.createDirectories(directory);
    }
    @GetMapping public List<Map<String,Object>> list(@RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="") String origin) {
        String query=q==null?"":q.trim().toLowerCase(Locale.ROOT);
        return jdbc.query("""
            SELECT id,original_name,mime_type,size_bytes,origin,created_at
            FROM library_files
            WHERE (?='' OR lower(original_name) LIKE ?)
              AND (?='' OR origin=?)
            ORDER BY created_at DESC LIMIT 500
            """,(rs,row)->view(rs),query,"%"+query+"%",origin,origin);
    }
    @PostMapping(consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> upload(@RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue="input") String origin) {
        if(!Set.of("input","output").contains(origin))throw bad("资料来源不合法");
        if(file==null||file.isEmpty())throw bad("请选择文件");
        if(file.getSize()>250L*1024*1024)throw bad("单个文件不能超过 250 MB");
        String original=safeName(file.getOriginalFilename());
        String ext=extension(original);
        String stored=UUID.randomUUID()+ext;
        Path target=directory.resolve(stored).normalize();
        if(!target.getParent().equals(directory))throw bad("文件名不合法");
        try{
            file.transferTo(target);
            String mime=file.getContentType()==null?"application/octet-stream":file.getContentType();
            String extracted=extractText(target,ext);
            String id=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO library_files(id,original_name,stored_name,mime_type,size_bytes,origin,extracted_text) VALUES(?,?,?,?,?,?,?)",
                id,original,stored,mime,file.getSize(),origin,extracted);
            return jdbc.queryForObject("SELECT id,original_name,mime_type,size_bytes,origin,created_at FROM library_files WHERE id=?",
                (rs,row)->view(rs),id);
        }catch(Exception ex){
            try{Files.deleteIfExists(target);}catch(IOException ignored){}
            if(ex instanceof ResponseStatusException r)throw r;
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,"文件保存失败，请检查本地磁盘空间");
        }
    }
    @GetMapping("/{id}/download") public ResponseEntity<Resource> download(@PathVariable String id){return serve(id,false);}
    @GetMapping("/{id}/preview") public ResponseEntity<Resource> preview(@PathVariable String id){
        Map<String,Object> item=metadata(id);
        String mime=String.valueOf(item.get("mime_type"));
        if(!(mime.startsWith("image/")||mime.startsWith("video/")))throw bad("该文件类型不支持在线预览");
        return serve(id,true);
    }
    @DeleteMapping("/{id}") public Map<String,Boolean> delete(@PathVariable String id){
        Map<String,Object> item=metadata(id);
        jdbc.update("DELETE FROM library_files WHERE id=?",id);
        try{Files.deleteIfExists(directory.resolve(String.valueOf(item.get("stored_name"))));}
        catch(IOException ex){throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,"记录已删除，但本地文件清理失败");}
        return Map.of("success",true);
    }
    private ResponseEntity<Resource> serve(String id,boolean inline){
        Map<String,Object> item=metadata(id);
        Path file=directory.resolve(String.valueOf(item.get("stored_name"))).normalize();
        if(!file.getParent().equals(directory)||!Files.isRegularFile(file))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"文件不存在");
        String name=String.valueOf(item.get("original_name"));
        MediaType type;
        try{type=MediaType.parseMediaType(String.valueOf(item.get("mime_type")));}catch(Exception ex){type=MediaType.APPLICATION_OCTET_STREAM;}
        ContentDisposition disposition=(inline?ContentDisposition.inline():ContentDisposition.attachment()).filename(name,StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(type).contentLength(number(item.get("size_bytes")))
            .header(HttpHeaders.CONTENT_DISPOSITION,disposition.toString())
            .header("X-Content-Type-Options","nosniff")
            .body(new FileSystemResource(file));
    }
    private Map<String,Object> metadata(String id){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM library_files WHERE id=?",id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"资料不存在");
        return rows.getFirst();
    }
    private static Map<String,Object> view(ResultSet rs)throws SQLException{
        String mime=rs.getString("mime_type");
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("id",rs.getString("id"));m.put("name",rs.getString("original_name"));m.put("mimeType",mime);
        m.put("size",rs.getLong("size_bytes"));m.put("origin",rs.getString("origin"));
        m.put("createdAt",rs.getString("created_at"));m.put("fileType",mime.startsWith("image/")?"image":mime.startsWith("video/")?"video":"document");
        m.put("previewUrl",(mime.startsWith("image/")||mime.startsWith("video/"))?"/api/v1/library/"+rs.getString("id")+"/preview":null);
        m.put("downloadUrl","/api/v1/library/"+rs.getString("id")+"/download");
        return m;
    }
    private static String extractText(Path file,String ext)throws IOException{
        if(!Set.of(".txt",".md",".csv",".json",".xml",".log",".yaml",".yml").contains(ext))return "";
        long size=Files.size(file);if(size>2*1024*1024)return "";
        String value=Files.readString(file,StandardCharsets.UTF_8);
        return value.length()>60000?value.substring(0,60000):value;
    }
    private static String safeName(String value){
        if(value==null||value.isBlank())throw bad("文件名为空");
        String name=Path.of(value.replace('\\','/')).getFileName().toString().replaceAll("[\\p{Cntrl}]","").trim();
        if(name.isBlank()||name.length()>240)throw bad("文件名长度不合法");
        return name;
    }
    private static String extension(String name){int i=name.lastIndexOf('.');return i<0?"":name.substring(i).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]","");}
    private static long number(Object value){return value instanceof Number n?n.longValue():0L;}
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
}
