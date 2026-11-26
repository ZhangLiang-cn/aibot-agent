package io.aibot.agent.task;
import io.aibot.agent.model.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class LocalTaskServiceTest {
 @TempDir Path temp;
 @Test void executesModelAndPersistsDownloadableArtifact()throws Exception{
  var ds=new DriverManagerDataSource("jdbc:sqlite:"+temp.resolve("test.db"));
  new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
  var jdbc=new JdbcTemplate(ds);var models=mock(ModelProfileService.class);
  var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  server.createContext("/v1/chat/completions",exchange->{
   try(exchange){exchange.getRequestBody().readAllBytes();byte[] bytes="{\"choices\":[{\"message\":{\"content\":\"测试交付结果\"}}]}".getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);}
  });
  server.start();
  try{
   when(models.get("m")).thenReturn(new ModelProfile("m","测试","Ollama","http://127.0.0.1:"+server.getAddress().getPort()+"/v1","mock","",0.7,2048,true,"",""));
   var service=new LocalTaskService(jdbc,models,new ObjectMapper(),temp.toString());service.initialize();
   var task=service.create(new LocalTaskService.Draft("测试任务","生成一份测试报告","m",null,0));
   service.tick();service.tick();
   assertEquals(1,service.runs().size());
   var run=service.runs().getFirst();assertEquals("SUCCEEDED",run.get("status"));
   var file=jdbc.queryForMap("SELECT * FROM library_files WHERE id=?",run.get("artifact_id"));
   assertEquals("output",file.get("origin"));assertEquals("测试交付结果",Files.readString(temp.resolve("library").resolve(file.get("stored_name").toString())));
   assertEquals(0,((Number)service.tasks().getFirst().get("enabled")).intValue());
   service.runNow(task.get("id").toString());service.tick();assertEquals(2,service.runs().size());
   jdbc.update("UPDATE local_task_runs SET status='RUNNING' WHERE id=?",run.get("id"));service.initialize();
   assertEquals("INTERRUPTED",jdbc.queryForObject("SELECT status FROM local_task_runs WHERE id=?",String.class,run.get("id")));
  }finally{server.stop(0);}
 }
}
