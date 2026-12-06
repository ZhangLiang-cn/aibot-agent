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
    private static final String VIEW_FIELDS = """
        id,original_name,mime_type,size_bytes,origin,created_at,
        CASE WHEN length(extracted_text)>0 THEN 1 ELSE 0 END AS has_text
        """;
    private static final Set<String> INLINE_IMAGES = Set.of("image/png","image/jpeg","image/gif","image/webp","image/avif","image/bmp");
    private static final Set<String> INLINE_VIDEO = Set.of("video/mp4","video/webm","video/ogg","video/quicktime");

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
            SELECT %s
            FROM library_files
            WHERE (?='' OR lower(original_name) LIKE ?)
              AND (?='' OR origin=?)
            ORDER BY created_at DESC LIMIT 500
            """.formatted(VIEW_FIELDS),(rs,row)->view(rs),query,"%"+query+"%",origin,origin);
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
            String extracted=DocumentText.excerpt(target,ext);
            String id=UUID.randomUUID().toString();
            jdbc.update("INSERT INTO library_files(id,original_name,stored_name,mime_type,size_bytes,origin,extracted_text) VALUES(?,?,?,?,?,?,?)",
                id,original,stored,mime,file.getSize(),origin,extracted);
            return jdbc.queryForObject("SELECT "+VIEW_FIELDS+" FROM library_files WHERE id=?",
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
        String mime=baseMime(String.valueOf(item.get("mime_type")));
        if(INLINE_IMAGES.contains(mime)||INLINE_VIDEO.contains(mime))return serve(id,true);
        Path path=storedFile(item);
        String excerpt=Objects.toString(item.get("extracted_text"),"");
        if(excerpt.isBlank()){
            excerpt=DocumentText.excerpt(path,extension(String.valueOf(item.get("original_name"))));
            if(excerpt.isBlank())throw bad("未提取到可预览文字，请下载原件");
            jdbc.update("UPDATE library_files SET extracted_text=? WHERE id=? AND COALESCE(extracted_text,'')=''",excerpt,id);
        }
        var text=new org.springframework.core.io.ByteArrayResource(excerpt.getBytes(StandardCharsets.UTF_8));
        return ResponseEntity.ok()
            .contentType(new MediaType("text","plain",StandardCharsets.UTF_8))
            .header("X-Content-Type-Options","nosniff")
            .header("Content-Security-Policy","default-src 'none'; sandbox")
            .body(text);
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
        Path file=storedFile(item);
        String name=String.valueOf(item.get("original_name"));
        MediaType type;
        try{type=MediaType.parseMediaType(baseMime(String.valueOf(item.get("mime_type"))));}
        catch(Exception ex){type=MediaType.APPLICATION_OCTET_STREAM;}
        ContentDisposition disposition=(inline?ContentDisposition.inline():ContentDisposition.attachment()).filename(name,StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(type).contentLength(number(item.get("size_bytes")))
            .header(HttpHeaders.CONTENT_DISPOSITION,disposition.toString())
            .header("X-Content-Type-Options","nosniff")
            .body(new FileSystemResource(file));
    }
    private Path storedFile(Map<String,Object> item){
        Path file=directory.resolve(String.valueOf(item.get("stored_name"))).normalize();
        if(!directory.equals(file.getParent())||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"文件不存在");
        return file;
    }
    private static String baseMime(String value){
        return value.split(";",2)[0].strip().toLowerCase(Locale.ROOT);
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
        String normalized=baseMime(mime);
        String kind=INLINE_IMAGES.contains(normalized)?"image":INLINE_VIDEO.contains(normalized)?"video":
            (rs.getBoolean("has_text")||DocumentText.canTry(extension(rs.getString("original_name")),rs.getLong("size_bytes")))?"text":null;
        m.put("createdAt",rs.getString("created_at"));
        m.put("fileType",INLINE_IMAGES.contains(normalized)?"image":INLINE_VIDEO.contains(normalized)?"video":"document");
        m.put("previewKind",kind);
        m.put("previewUrl",kind==null?null:"/api/v1/library/"+rs.getString("id")+"/preview");
        m.put("downloadUrl","/api/v1/library/"+rs.getString("id")+"/download");
        return m;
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
