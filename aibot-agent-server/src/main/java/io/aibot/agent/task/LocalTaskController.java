package io.aibot.agent.task;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
@RestController
@RequestMapping("/api/v1/tasks")
public class LocalTaskController {
 private final LocalTaskService service;
 public LocalTaskController(LocalTaskService service){this.service=service;}
 @GetMapping public List<Map<String,Object>> list(){return service.tasks();}
 @GetMapping("/runs") public List<Map<String,Object>> runs(){return service.runs();}
 @PostMapping public Map<String,Object> create(@RequestBody LocalTaskService.Draft draft){return service.create(draft);}
 @PostMapping("/{id}/disable") public Map<String,Boolean> disable(@PathVariable String id){service.disable(id);return Map.of("success",true);}
 @PostMapping("/{id}/run") public Map<String,Boolean> run(@PathVariable String id){service.runNow(id);return Map.of("success",true);}
 @PostMapping("/runs/{id}/cancel") public Map<String,Boolean> cancel(@PathVariable String id){service.cancel(id);return Map.of("success",true);}
 @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<Map<String,String>> error(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",Objects.toString(e.getReason(),"操作失败")));}
}
