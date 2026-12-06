package io.aibot.agent.task;

import com.sun.net.httpserver.HttpServer;
import io.aibot.agent.model.ModelProfile;
import io.aibot.agent.model.ModelProfileService;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalTaskServiceTest {
 @TempDir Path temp;
 JdbcTemplate jdbc;
 ModelProfileService models;
 ObjectMapper mapper=new ObjectMapper();
 LocalTaskService service;
 HttpServer server;
 AtomicReference<String> reply=new AtomicReference<>();
 AtomicReference<JsonNode> request=new AtomicReference<>();
 AtomicInteger calls=new AtomicInteger();

 @BeforeEach void start()throws Exception{
  var ds=new DriverManagerDataSource("jdbc:sqlite:"+temp.resolve("test.db"));
  new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
  jdbc=new JdbcTemplate(ds);models=mock(ModelProfileService.class);
  server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  reply.set(response("stop","测试交付结果"));
  server.createContext("/v1/chat/completions",exchange->{
   try(exchange){
    calls.incrementAndGet();
    request.set(mapper.readTree(exchange.getRequestBody().readAllBytes()));
    byte[] bytes=reply.get().getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type","application/json");
    exchange.sendResponseHeaders(200,bytes.length);
    exchange.getResponseBody().write(bytes);
   }
  });
  server.start();
  when(models.get("m")).thenReturn(new ModelProfile("m","测试","Ollama","http://127.0.0.1:"+server.getAddress().getPort()+"/v1","mock","",0.23,2048,true,"",""));
  service=new LocalTaskService(jdbc,models,mapper,temp.toString());service.initialize();
 }
 @AfterEach void stop(){if(server!=null)server.stop(0);}
 String response(String reason,String text){
  return mapper.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason",reason,"message",Map.of("content",text)))));
 }
 String task(String expected,int interval,Long due){
  return service.create(new LocalTaskService.Draft("测试任务","生成一份测试报告","m",due,interval,expected)).get("id").toString();
 }
 Map<String,Object> latest(){return service.runs().getFirst();}
 void noDelivery(){assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM library_files WHERE origin='output'",Integer.class));}
 static void rejected(int status,org.junit.jupiter.api.function.Executable f){
  assertEquals(status,assertThrows(ResponseStatusException.class,f).getStatusCode().value());
 }

 @Test void draftIsNotArchivedUntilAcceptedAndReceiptCannotReplay()throws Exception{
  var t=task(null,0,null); service.tick();service.tick();
  assertEquals(1,calls.get());
  assertEquals(0.23,request.get().path("temperature").asDouble(),1e-9);
  var run=latest();String id=run.get("id").toString();
  assertEquals("REVIEW_REQUIRED",run.get("status"));
  assertEquals("REVIEW_REQUIRED",run.get("verification"));
  assertNull(run.get("artifact_id"));noDelivery();
  var first=service.review(id);assertEquals("测试交付结果",first.draftText());
  service=new LocalTaskService(jdbc,models,mapper,temp.toString());service.initialize();
  rejected(403,()->service.accept(id,first.reviewToken(),new LocalTaskService.Acceptance(true,"已验收")));
  var current=service.review(id);
  rejected(403,()->service.accept(id,null,new LocalTaskService.Acceptance(true,"已验收")));
  rejected(400,()->service.accept(id,current.reviewToken(),new LocalTaskService.Acceptance(false,"已验收")));
  rejected(400,()->service.accept(id,current.reviewToken(),new LocalTaskService.Acceptance(true," ")));
  String artifact=service.accept(id,current.reviewToken(),new LocalTaskService.Acceptance(true,"已验收"));
  assertEquals(artifact,latest().get("artifact_id"));assertEquals("HUMAN_ACCEPTED",latest().get("verification"));
  var file=jdbc.queryForMap("SELECT * FROM library_files WHERE id=?",artifact);
  assertEquals("测试交付结果",Files.readString(temp.resolve("library").resolve(file.get("stored_name").toString())));
  rejected(409,()->service.accept(id,current.reviewToken(),new LocalTaskService.Acceptance(true,"重复")));
  rejected(409,()->service.review(id));
  assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM library_files WHERE origin='output'",Integer.class));
  assertEquals(0,((Number)jdbc.queryForMap("SELECT * FROM local_tasks WHERE id=?",t).get("enabled")).intValue());
 }
 @Test void exactCriterionPublishesOnMatchButFailsWithoutArtifactOnMismatch(){
  task("目标",0,null);service.tick();
  assertEquals("FAILED",latest().get("status"));assertTrue(latest().get("error").toString().contains("精确"));noDelivery();
  task(" 测试交付结果 ",0,null);service.tick();
  assertEquals("SUCCEEDED",latest().get("status"));assertEquals("EXACT_MATCH",latest().get("verification"));
  assertNotNull(latest().get("artifact_id"));
 }
 @Test void abnormalAndUnusableResponsesNeverCountAsCompleted(){
  for(String body:List.of(
      response("length","looks useful but truncated"),response("tool_calls","looks useful"),response("stop","   "),response("stop","\u200b\ufeff"),
      "{\"choices\":[{\"message\":{\"content\":\"finish is missing\"}}]}",
      "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"reasoning_content\":\"no final answer\"}}]}",
      "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":{},\"refusal\":null}}]}",
      "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"cannot\",\"refusal\":\"refused\"}}]}")){
   reply.set(body);task(null,0,null);service.tick();
   assertEquals("FAILED",latest().get("status"));noDelivery();
  }
  assertEquals(8,service.runs().size());
 }
 @Test void manualRunDoesNotResumePausedRecurrenceAndDoubleClickCoalesces(){
  long future=System.currentTimeMillis()+60000;
  var id=task(null,5,future);
  service.disable(id);service.runNow(id);service.runNow(id);service.tick();service.tick();
  assertEquals(1,calls.get());
  var row=jdbc.queryForMap("SELECT * FROM local_tasks WHERE id=?",id);
  assertEquals(0,((Number)row.get("enabled")).intValue());assertEquals(future,((Number)row.get("next_run")).longValue());
  assertEquals(0,jdbc.queryForObject("SELECT manual_pending FROM local_task_options WHERE task_id=?",Integer.class,id));
 }
 @Test void manualAndSimultaneouslyDueDoNotGenerateTwice(){
  var id=task(null,5,null); service.runNow(id);service.tick();service.tick();
  assertEquals(1,calls.get());
  assertEquals(1,jdbc.queryForObject("SELECT enabled FROM local_tasks WHERE id=?",Integer.class,id));
  assertTrue(jdbc.queryForObject("SELECT next_run FROM local_tasks WHERE id=?",Long.class,id)>System.currentTimeMillis()+290000);
 }
 @Test void previousAcceptedRowsRemainUnverifiedAndInterruptedRunsAreNotRetried(){
  var id=task(null,5,System.currentTimeMillis()+60000);
  jdbc.update("INSERT INTO local_task_runs(id,task_id,status,created_at) VALUES('legacy',?,'SUCCEEDED',1)",id);
  jdbc.update("INSERT INTO local_task_runs(id,task_id,status,created_at) VALUES('interrupted',?,'RUNNING',2)",id);
  service.initialize();service.tick();
  assertEquals(0,calls.get());
  assertEquals("INTERRUPTED",latest().get("status"));
  assertEquals("LEGACY_UNVERIFIED",service.runs().getLast().get("verification"));
 }
 @Test void explicitJsonContractRejectsDuplicatesTrailingDataAndProse(){
  for(String invalid:List.of("{\"value\":1,\"value\":2}", "{} {}", "This is a report","42","\u0060\u0060\u0060json\n{}\n\u0060\u0060\u0060")){
   reply.set(response("stop",invalid));
   service.create(new LocalTaskService.Draft("JSON task","run","m",null,0,null,"JSON"));
   service.tick();assertEquals("FAILED",latest().get("status"));noDelivery();
   assertTrue(request.get().path("messages").path(0).path("content").asText().contains("只返回一个合法 JSON 对象或数组"));
  }
  reply.set(response("stop","{\"value\":5}"));
  service.create(new LocalTaskService.Draft("JSON task","run","m",null,0,null,"JSON"));
  service.tick();
  assertEquals("REVIEW_REQUIRED",latest().get("status"));noDelivery();
  String id=latest().get("id").toString();
  String artifact=service.accept(id,service.review(id).reviewToken(),new LocalTaskService.Acceptance(true,"已验收"));
  var file=jdbc.queryForMap("SELECT original_name,mime_type FROM library_files WHERE id=?",artifact);
  assertTrue(file.get("original_name").toString().endsWith(".json"));
  assertEquals("application/json",file.get("mime_type"));
 }
 @Test void resumeIsExplicitRepeatOnlyAndIdempotent(){
  var id=task(null,5,null);
  service.disable(id);
  long start=System.currentTimeMillis();
  service.enable(id);
  long next=jdbc.queryForObject("SELECT next_run FROM local_tasks WHERE id=?",Long.class,id);
  assertTrue(next>=start+300_000&&next<=System.currentTimeMillis()+300_000);
  assertEquals(1,jdbc.queryForObject("SELECT enabled FROM local_tasks WHERE id=?",Integer.class,id));
  service.enable(id);
  assertEquals(next,jdbc.queryForObject("SELECT next_run FROM local_tasks WHERE id=?",Long.class,id));
  service.tick();
  assertEquals(0,calls.get());
  rejected(409,()->service.enable(task(null,0,null)));
 }
 @Test void reviewOriginGuardAllowsOnlyLocalSameOrigin(){
  var r=new MockHttpServletRequest();
  r.setRemoteAddr("127.0.0.1");r.setServerName("127.0.0.1");r.setServerPort(8080);r.setScheme("http");
  LocalTaskController.requireLocalReview(r);
  r.addHeader("Origin","http://127.0.0.1:8080");
  LocalTaskController.requireLocalReview(r);
  r.removeHeader("Origin");r.addHeader("Origin","http://127.0.0.1:9999");
  rejected(403,()->LocalTaskController.requireLocalReview(r));
  r.removeHeader("Origin");r.addHeader("Sec-Fetch-Site","cross-site");
  rejected(403,()->LocalTaskController.requireLocalReview(r));
  r.removeHeader("Sec-Fetch-Site");r.setServerName("internal.invalid");
  rejected(403,()->LocalTaskController.requireLocalReview(r));
 }
}
