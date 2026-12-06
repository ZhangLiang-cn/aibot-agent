package io.aibot.agent.task;

import io.aibot.agent.chat.GroundedDateGuard;
import io.aibot.agent.model.ModelConnectionTester;
import io.aibot.agent.model.ModelProfile;
import io.aibot.agent.model.ModelProfileService;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
public class LocalTaskService {
 private static final ObjectMapper STRICT_JSON=tools.jackson.databind.json.JsonMapper.builder()
     .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
     .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 private static final int MAX_RESPONSE_BYTES=4*1024*1024;
 private final JdbcTemplate jdbc;
 private final TransactionTemplate tx;
 private final ModelProfileService models;
 private final ObjectMapper mapper;
 private final Path library;
 private final byte[] reviewKey=new SecureRandom().generateSeed(32);
 private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
 private volatile boolean ready;

 public LocalTaskService(JdbcTemplate jdbc,ModelProfileService models,ObjectMapper mapper,
                         @Value("${aibot.data-dir}") String directory)throws Exception{
  this.jdbc=jdbc;
  this.tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
  this.models=models;
  this.mapper=mapper;
  this.library=Path.of(directory).toAbsolutePath().resolve("library");
  Files.createDirectories(library);
 }
 @EventListener(ApplicationReadyEvent.class) public void initialize(){
  jdbc.update("UPDATE local_task_runs SET status='INTERRUPTED',error='上次退出，未确认完成；请手动重试',finished_at=? WHERE status='RUNNING'",System.currentTimeMillis());
  ready=true;
 }
 public record Draft(String title,String prompt,String modelId,Long dueAt,Integer intervalMinutes,String expectedText,String responseFormat){
  public Draft(String title,String prompt,String modelId,Long dueAt,Integer intervalMinutes){this(title,prompt,modelId,dueAt,intervalMinutes,null,null);}
  public Draft(String title,String prompt,String modelId,Long dueAt,Integer intervalMinutes,String expectedText){this(title,prompt,modelId,dueAt,intervalMinutes,expectedText,null);}
 }
 public record Acceptance(Boolean confirmed,String note){}
 public record Review(String draftText,String reviewToken){}
 private record Run(String id,String title,String prompt,String modelId,String expectedText,String responseFormat){}
 private record ReviewContent(String title,String text,String responseFormat){}

 public List<Map<String,Object>> tasks(){
  return jdbc.queryForList("""
      SELECT t.*,o.expected_text,coalesce(o.response_format,'TEXT') response_format,coalesce(o.manual_pending,0) manual_pending
      FROM local_tasks t LEFT JOIN local_task_options o ON o.task_id=t.id
      ORDER BY t.created_at DESC LIMIT 200
      """);
 }
 public List<Map<String,Object>> runs(){
  return jdbc.queryForList("""
      SELECT r.*,t.title,a.accepted_at,a.note acceptance_note,
             CASE WHEN r.status='REVIEW_REQUIRED' THEN 'REVIEW_REQUIRED'
                  WHEN r.status='SUCCEEDED' THEN coalesce(a.verification,'LEGACY_UNVERIFIED')
                  ELSE 'NOT_ACCEPTED' END verification
      FROM local_task_runs r JOIN local_tasks t ON r.task_id=t.id
      LEFT JOIN local_task_run_acceptance a ON a.run_id=r.id
      ORDER BY r.created_at DESC,r.rowid DESC LIMIT 200
      """);
 }
 public Map<String,Object> create(Draft d){
  if(d==null||!validInput(d.title(),120)||!validInput(d.prompt(),24000))throw bad("任务名称或内容不合法");
  if(d.modelId()==null||d.modelId().isBlank()||!models.get(d.modelId()).enabled())throw bad("请选择已启用的模型");
  String expected=d.expectedText()==null||d.expectedText().isBlank()?null:d.expectedText().strip();
  if(expected!=null&&!validInput(expected,2000))throw bad("预期结果不合法或超过 2000 个字符");
  String format=d.responseFormat()==null?"TEXT":d.responseFormat();
  if(!Set.of("TEXT","JSON").contains(format))throw bad("输出格式仅支持 TEXT 或 JSON");
  if(expected!=null&&"JSON".equals(format)&&!usableJson(expected))throw bad("JSON 任务的预期结果须为合法 JSON 对象或数组");
  int interval=d.intervalMinutes()==null?0:d.intervalMinutes();
  if(interval<0||interval>525600||(interval>0&&interval<5))throw bad("重复间隔至少5分钟");
  long now=System.currentTimeMillis(),due=d.dueAt()==null?now:d.dueAt();
  if(due<now-60000||due>now+366L*86400000)throw bad("执行时间不合法");
  String id=UUID.randomUUID().toString();
  return tx.execute(s->{
   jdbc.update("INSERT INTO local_tasks(id,title,prompt,model_id,next_run,interval_minutes,enabled,created_at) VALUES(?,?,?,?,?,?,1,?)",
       id,d.title().strip(),d.prompt().strip(),d.modelId(),due,interval,now);
   jdbc.update("INSERT INTO local_task_options(task_id,expected_text,response_format) VALUES(?,?,?)",id,expected,format);
   return jdbc.queryForMap("SELECT t.*,o.expected_text,o.response_format,o.manual_pending FROM local_tasks t JOIN local_task_options o ON o.task_id=t.id WHERE t.id=?",id);
  });
 }
 public void disable(String id){
  if(jdbc.update("UPDATE local_tasks SET enabled=0 WHERE id=?",id)==0)throw bad("任务不存在");
 }
 public void enable(String id){
  tx.executeWithoutResult(s->{
   var rows=jdbc.queryForList("SELECT interval_minutes,enabled FROM local_tasks WHERE id=?",id);
   if(rows.isEmpty())throw bad("任务不存在");
   int interval=((Number)rows.getFirst().get("interval_minutes")).intValue();
   if(interval==0)throw conflict("仅重复任务可恢复排期；单次任务请使用立即运行");
   jdbc.update("UPDATE local_tasks SET enabled=1,next_run=? WHERE id=? AND enabled=0",
       System.currentTimeMillis()+interval*60000L,id);
  });
 }
 public void runNow(String id){
  tx.executeWithoutResult(s->{
   if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM local_tasks WHERE id=?)",Boolean.class,id)))throw bad("任务不存在");
   if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM local_task_runs WHERE task_id=? AND status='RUNNING')",Boolean.class,id)))
    throw conflict("任务正在运行，本次没有重复排队");
   jdbc.update("INSERT INTO local_task_options(task_id,manual_pending) VALUES(?,1) ON CONFLICT(task_id) DO UPDATE SET manual_pending=1",id);
  });
 }
 public void cancel(String id){
  if(jdbc.update("UPDATE local_task_runs SET status='CANCELLED',finished_at=?,error='用户取消；已发出的模型请求可能继续，结果不保存' WHERE id=? AND status='RUNNING'",
      System.currentTimeMillis(),id)==0)throw bad("该记录不在运行中");
 }
 private Run claim(){
  return tx.execute(s->{
   long now=System.currentTimeMillis();
   var due=jdbc.queryForList("""
       SELECT t.*,o.expected_text,coalesce(o.response_format,'TEXT') response_format,coalesce(o.manual_pending,0) manual_pending
       FROM local_tasks t LEFT JOIN local_task_options o ON o.task_id=t.id
       WHERE coalesce(o.manual_pending,0)=1 OR (t.enabled=1 AND t.next_run<=?)
       ORDER BY manual_pending DESC,t.next_run,t.created_at LIMIT 1
       """,now);
   if(due.isEmpty())return null;
   var t=due.getFirst();
   String taskId=t.get("id").toString();
   boolean manual=((Number)t.get("manual_pending")).intValue()==1;
   boolean scheduleDue=((Number)t.get("enabled")).intValue()==1&&((Number)t.get("next_run")).longValue()<=now;
   if(scheduleDue){
    int interval=((Number)t.get("interval_minutes")).intValue();
    if(jdbc.update("UPDATE local_tasks SET enabled=?,next_run=? WHERE id=? AND enabled=1 AND next_run=?",
        interval>0?1:0,interval>0?now+interval*60000L:now,taskId,t.get("next_run"))!=1)return null;
   }
   if(manual)jdbc.update("UPDATE local_task_options SET manual_pending=0 WHERE task_id=? AND manual_pending=1",taskId);
   // A simultaneous due schedule and manual request form one run. A disabled schedule stays disabled.
   String run=UUID.randomUUID().toString();
   jdbc.update("INSERT INTO local_task_runs(id,task_id,status,created_at) VALUES(?,?,'RUNNING',?)",run,taskId,now);
   return new Run(run,(String)t.get("title"),(String)t.get("prompt"),(String)t.get("model_id"),(String)t.get("expected_text"),(String)t.get("response_format"));
  });
 }
 @Scheduled(fixedDelay=3000) public synchronized void tick(){
  if(!ready)return;
  Run run=claim();
  if(run==null)return;
  try{
   String abstention="TEXT".equals(run.responseFormat())&&run.expectedText()==null
       ?GroundedDateGuard.unsupportedInlineDate(run.prompt()):null;
   String answer=abstention==null?generate(run):abstention;
   if("JSON".equals(run.responseFormat())&&!usableJson(answer))throw new IllegalStateException("模型没有返回合法 JSON 对象或数组");
   if(run.expectedText()!=null){
    if(!answer.strip().equals(run.expectedText()))throw new IllegalStateException("模型输出不符合设定的精确验收结果");
    publish(run.id(),run.title(),answer,run.responseFormat(),"RUNNING","EXACT_MATCH",null);
   }else{
    tx.executeWithoutResult(s->{
     if(jdbc.update("UPDATE local_task_runs SET status='REVIEW_REQUIRED',finished_at=? WHERE id=? AND status='RUNNING'",
        System.currentTimeMillis(),run.id())==1)
      jdbc.update("INSERT INTO local_task_run_drafts(run_id,content) VALUES(?,?)",run.id(),answer);
    });
   }
  }catch(Exception e){
   if(e instanceof InterruptedException)Thread.currentThread().interrupt();
   String msg=e instanceof IllegalStateException?Objects.toString(e.getMessage(),"任务失败"):"任务执行失败（"+e.getClass().getSimpleName()+"）";
   jdbc.update("UPDATE local_task_runs SET status='FAILED',error=?,finished_at=? WHERE id=? AND status='RUNNING'",msg,System.currentTimeMillis(),run.id());
  }
 }
 private String generate(Run run)throws Exception{
  ModelProfile model=models.get(run.modelId());
  if(!model.enabled())throw new IllegalStateException("模型已停用");
  var endpoint=ModelConnectionTester.chatEndpoint(model.baseUrl());
  if(endpoint.getHost()==null||endpoint.getUserInfo()!=null||!("https".equals(endpoint.getScheme())
      ||("http".equals(endpoint.getScheme())&&Set.of("localhost","127.0.0.1","[::1]").contains(endpoint.getHost()))))
   throw new IllegalStateException("模型地址必须是HTTPS或本机HTTP");
  if(!Double.isFinite(model.temperature())||model.temperature()<0||model.temperature()>2)
   throw new IllegalStateException("模型温度参数无效");
  String instruction="你是AIBOT本地任务助手。直接输出用户需要的最终文本。只完成文本工作，不假装已联网、操作外部系统或生成其他文件。仅使用用户提供的事实资料，不补造名称、日期、指标、执行结果或证据。资料没有提供的事实必须明确标记为未知。";
  if("JSON".equals(run.responseFormat()))instruction+=" 只返回一个合法 JSON 对象或数组，不要添加代码围栏或解释。";
  var payload=Map.of("model",model.model(),"stream",false,"max_tokens",model.maxTokens(),"temperature",model.temperature(),
      "messages",List.of(Map.of("role","system","content",instruction),
      Map.of("role","user","content",run.prompt())));
  var builder=HttpRequest.newBuilder(endpoint).timeout(Duration.ofMinutes(3)).header("Content-Type","application/json");
  if(!model.apiKey().isBlank())builder.header("Authorization","Bearer "+model.apiKey());
  var response=http.send(builder.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload))).build(),HttpResponse.BodyHandlers.ofInputStream());
  try(var stream=response.body()){
   if(response.statusCode()<200||response.statusCode()>=300)throw new IllegalStateException("模型返回HTTP "+response.statusCode());
   byte[] bytes=stream.readNBytes(MAX_RESPONSE_BYTES+1);
   if(bytes.length>MAX_RESPONSE_BYTES)throw new IllegalStateException("模型响应超过限制");
   var choice=mapper.readTree(bytes).path("choices").path(0);
   var finish=choice.path("finish_reason");
   if(!finish.isTextual()||!"stop".equals(finish.asText()))throw new IllegalStateException("模型未报告正常结束，答复可能截断或不可验收");
   var message=choice.path("message");
   var refusal=message.path("refusal");
   if(!refusal.isMissingNode()&&!refusal.isNull()&&(!refusal.isTextual()||!refusal.asText().isBlank()))
    throw new IllegalStateException("模型拒绝生成交付文本");
   var content=message.path("content");
   String answer=content.isTextual()?content.asText():"";
   if(!validInput(answer,MAX_RESPONSE_BYTES))throw new IllegalStateException("模型没有返回有效的交付文本");
   return answer;
  }
 }

 public Review review(String id){
  var content=requireReview(id);
  return new Review(content.text(),token(id,content.text()));
 }
 public String accept(String id,String reviewToken,Acceptance acceptance){
  if(reviewToken==null||reviewToken.length()!=43)
   throw new ResponseStatusException(HttpStatus.FORBIDDEN,"缺少或无效的本次验收令牌");
  if(acceptance==null||!Boolean.TRUE.equals(acceptance.confirmed())||!validInput(acceptance.note(),500))
   throw bad("必须确认已核对交付内容并填写 1–500 字验收说明");
  var content=requireReview(id);
  if(!MessageDigest.isEqual(token(id,content.text()).getBytes(StandardCharsets.US_ASCII),reviewToken.getBytes(StandardCharsets.UTF_8)))
   throw new ResponseStatusException(HttpStatus.FORBIDDEN,"验收令牌无效，请重新打开草稿");
  try{return publish(id,content.title(),content.text(),content.responseFormat(),"REVIEW_REQUIRED","HUMAN_ACCEPTED",acceptance.note().strip());}
  catch(java.io.IOException e){throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,"交付文件写入失败，草稿未变更");}
 }
 private ReviewContent requireReview(String id){
  var rows=jdbc.query("""
     SELECT t.title,d.content,coalesce(o.response_format,'TEXT') response_format
     FROM local_task_runs r JOIN local_tasks t ON t.id=r.task_id
     LEFT JOIN local_task_options o ON o.task_id=t.id
     JOIN local_task_run_drafts d ON d.run_id=r.id WHERE r.id=? AND r.status='REVIEW_REQUIRED'
     """,(rs,n)->new ReviewContent(rs.getString(1),rs.getString(2),rs.getString(3)),id);
  return rows.stream().findFirst().orElseThrow(()->conflict("任务记录不在待验收状态"));
 }
 private String token(String id,String text){
  try{
   var digest=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
   var mac=Mac.getInstance("HmacSHA256");
   mac.init(new SecretKeySpec(reviewKey,"HmacSHA256"));
   mac.update(id.getBytes(StandardCharsets.UTF_8));
   mac.update((byte)0);
   return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(digest));
  }catch(java.security.GeneralSecurityException e){throw new IllegalStateException("无法签发验收令牌",e);}
 }
 private String publish(String id,String title,String text,String format,String status,String verification,String note)throws java.io.IOException{
  boolean json="JSON".equals(format);
  String suffix=json?".json":".md",artifact=UUID.randomUUID().toString(),stored=artifact+suffix;
  Path file=library.resolve(stored);
  byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
  boolean created=false;
  try{
   try(var output=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)){created=true;output.write(bytes);}
   tx.executeWithoutResult(s->{
    long now=System.currentTimeMillis();
    if(jdbc.update("UPDATE local_task_runs SET status='SUCCEEDED',artifact_id=?,finished_at=?,error='' WHERE id=? AND status=?",artifact,now,id,status)!=1)
     throw conflict("任务状态已改变，未交付文件");
    String safeTitle=title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_");
    jdbc.update("INSERT INTO library_files(id,original_name,stored_name,mime_type,size_bytes,origin,extracted_text) VALUES(?,?,?,?,?,'output',?)",
        artifact,safeTitle+suffix,stored,json?"application/json":"text/markdown",bytes.length,text);
    jdbc.update("INSERT INTO local_task_run_acceptance(run_id,verification,note,accepted_at) VALUES(?,?,?,?)",id,verification,note,now);
    if("REVIEW_REQUIRED".equals(status))jdbc.update("DELETE FROM local_task_run_drafts WHERE run_id=?",id);
   });
  }catch(RuntimeException|java.io.IOException failure){
   if(created)try{Files.deleteIfExists(file);}catch(java.io.IOException cleanup){failure.addSuppressed(cleanup);}
   throw failure;
  }
  return artifact;
 }
 private static boolean usableJson(String text){
  try{
   var parsed=STRICT_JSON.readTree(text);
   return parsed!=null&&(parsed.isObject()||parsed.isArray());
  }catch(tools.jackson.core.JacksonException e){return false;}
 }
 private static boolean validInput(String value,int limit){
  if(value==null||value.length()>limit)return false;
  boolean visible=false;
  for(int i=0;i<value.length();){
   int cp=value.codePointAt(i);
   int type=Character.getType(cp);
   if(type==Character.SURROGATE||(Character.isISOControl(cp)&&cp!='\t'&&cp!='\n'&&cp!='\r'))return false;
   if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&type!=Character.FORMAT
       &&type!=Character.NON_SPACING_MARK&&type!=Character.ENCLOSING_MARK&&type!=Character.COMBINING_SPACING_MARK)visible=true;
   i+=Character.charCount(cp);
  }
  return visible;
 }
 private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
 private static ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
