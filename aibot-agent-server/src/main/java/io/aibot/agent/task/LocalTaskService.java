package io.aibot.agent.task;
import io.aibot.agent.model.*;
import java.net.http.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
@Service
public class LocalTaskService {
 private final JdbcTemplate jdbc;private final ModelProfileService models;private final ObjectMapper mapper;private final Path library;
 private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
 private volatile boolean ready;
 public LocalTaskService(JdbcTemplate jdbc,ModelProfileService models,ObjectMapper mapper,@Value("${aibot.data-dir}") String directory)throws Exception{
  this.jdbc=jdbc;this.models=models;this.mapper=mapper;this.library=Path.of(directory).toAbsolutePath().resolve("library");Files.createDirectories(library);
 }
 @EventListener(ApplicationReadyEvent.class) public void initialize(){
  jdbc.update("UPDATE local_task_runs SET status='INTERRUPTED',error='上次退出，未确认完成；请手动重试',finished_at=? WHERE status='RUNNING'",System.currentTimeMillis());ready=true;
 }
 public record Draft(String title,String prompt,String modelId,Long dueAt,Integer intervalMinutes){}
 public List<Map<String,Object>> tasks(){return jdbc.queryForList("SELECT * FROM local_tasks ORDER BY created_at DESC LIMIT 200");}
 public List<Map<String,Object>> runs(){return jdbc.queryForList("SELECT r.*,t.title FROM local_task_runs r JOIN local_tasks t ON r.task_id=t.id ORDER BY r.created_at DESC LIMIT 200");}
 public Map<String,Object> create(Draft d){
  if(d.title()==null||d.title().isBlank()||d.title().length()>120||d.prompt()==null||d.prompt().isBlank()||d.prompt().length()>24000)throw bad("任务名称或内容不合法");
  if(d.modelId()==null||d.modelId().isBlank()||!models.get(d.modelId()).enabled())throw bad("请选择已启用的模型");
  int interval=d.intervalMinutes()==null?0:d.intervalMinutes();if(interval<0||interval>525600||(interval>0&&interval<5))throw bad("重复间隔至少5分钟");
  long now=System.currentTimeMillis(),due=d.dueAt()==null?now:d.dueAt();if(due<now-60000||due>now+366L*86400000)throw bad("执行时间不合法");
  String id=UUID.randomUUID().toString();jdbc.update("INSERT INTO local_tasks(id,title,prompt,model_id,next_run,interval_minutes,enabled,created_at) VALUES(?,?,?,?,?,?,1,?)",id,d.title().trim(),d.prompt().trim(),d.modelId(),due,interval,now);return jdbc.queryForMap("SELECT * FROM local_tasks WHERE id=?",id);
 }
 public void disable(String id){if(jdbc.update("UPDATE local_tasks SET enabled=0 WHERE id=?",id)==0)throw bad("任务不存在");}
 public void runNow(String id){if(jdbc.update("UPDATE local_tasks SET enabled=1,next_run=? WHERE id=?",System.currentTimeMillis(),id)==0)throw bad("任务不存在");}
 public void cancel(String id){if(jdbc.update("UPDATE local_task_runs SET status='CANCELLED',finished_at=?,error='用户取消；已发出的模型请求可能继续，结果不保存' WHERE id=? AND status='RUNNING'",System.currentTimeMillis(),id)==0)throw bad("该记录不在运行中");}
 @Scheduled(fixedDelay=3000) public synchronized void tick(){
  if(!ready)return;var due=jdbc.queryForList("SELECT * FROM local_tasks WHERE enabled=1 AND next_run<=? ORDER BY next_run LIMIT 1",System.currentTimeMillis());if(due.isEmpty())return;
  var t=due.getFirst();String taskId=t.get("id").toString();long now=System.currentTimeMillis();int interval=((Number)t.get("interval_minutes")).intValue();
  if(jdbc.update("UPDATE local_tasks SET enabled=?,next_run=? WHERE id=? AND enabled=1 AND next_run=?",interval>0?1:0,interval>0?now+interval*60000L:now,taskId,t.get("next_run"))!=1)return;
  String run=UUID.randomUUID().toString();jdbc.update("INSERT INTO local_task_runs(id,task_id,status,created_at) VALUES(?,?,'RUNNING',?)",run,taskId,now);
  Path file=null;String artifact=null;
  try{
   ModelProfile model=models.get(t.get("model_id").toString());if(!model.enabled())throw new IllegalStateException("模型已停用");
   var endpoint=ModelConnectionTester.chatEndpoint(model.baseUrl());
   if(endpoint.getHost()==null||endpoint.getUserInfo()!=null||!("https".equals(endpoint.getScheme())||("http".equals(endpoint.getScheme())&&Set.of("localhost","127.0.0.1","[::1]").contains(endpoint.getHost()))))throw new IllegalStateException("模型地址必须是HTTPS或本机HTTP");
   var payload=Map.of("model",model.model(),"stream",false,"max_tokens",model.maxTokens(),"messages",List.of(Map.of("role","system","content","你是AIBOT本地任务助手。只完成文本工作，不假装已联网、操作外部系统或生成其他文件。无依据时明确说明。"),Map.of("role","user","content",t.get("prompt").toString())));
   var builder=HttpRequest.newBuilder(endpoint).timeout(Duration.ofMinutes(3)).header("Content-Type","application/json");if(!model.apiKey().isBlank())builder.header("Authorization","Bearer "+model.apiKey());
   var response=http.send(builder.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload))).build(),HttpResponse.BodyHandlers.ofInputStream());
   String answer;try(var stream=response.body()){
    if(response.statusCode()<200||response.statusCode()>=300)throw new IllegalStateException("模型返回HTTP "+response.statusCode());
    byte[] bytes=stream.readNBytes(4*1024*1024+1);if(bytes.length>4*1024*1024)throw new IllegalStateException("模型响应超过限制");
    answer=mapper.readTree(new String(bytes,StandardCharsets.UTF_8)).path("choices").path(0).path("message").path("content").asString("");
   }
   if(answer.isBlank())throw new IllegalStateException("模型没有返回文本");
   if(!"RUNNING".equals(jdbc.queryForObject("SELECT status FROM local_task_runs WHERE id=?",String.class,run)))return;
   artifact=UUID.randomUUID().toString();String stored=artifact+".md";file=library.resolve(stored);byte[] bytes=answer.getBytes(StandardCharsets.UTF_8);Files.write(file,bytes,StandardOpenOption.CREATE_NEW);
   String title=t.get("title").toString().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_");
   jdbc.update("INSERT INTO library_files(id,original_name,stored_name,mime_type,size_bytes,origin,extracted_text) VALUES(?,?,?,?,?,'output',?)",artifact,title+".md",stored,"text/markdown",bytes.length,answer);
   if(jdbc.update("UPDATE local_task_runs SET status='SUCCEEDED',artifact_id=?,finished_at=? WHERE id=? AND status='RUNNING'",artifact,System.currentTimeMillis(),run)!=1){jdbc.update("DELETE FROM library_files WHERE id=?",artifact);Files.deleteIfExists(file);}
  }catch(Exception e){
   if(artifact!=null)jdbc.update("DELETE FROM library_files WHERE id=?",artifact);
   if(file!=null)try{Files.deleteIfExists(file);}catch(Exception ignored){}
   String msg=e instanceof IllegalStateException?Objects.toString(e.getMessage(),"任务失败"):"任务执行失败（"+e.getClass().getSimpleName()+"）";
   jdbc.update("UPDATE local_task_runs SET status='FAILED',error=?,finished_at=? WHERE id=? AND status='RUNNING'",msg,System.currentTimeMillis(),run);
  }
 }
 private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
}
