package io.aibot.agent.task;
import java.util.*;
import java.net.URI;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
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
 @PostMapping("/{id}/enable") public Map<String,Boolean> enable(@PathVariable String id){service.enable(id);return Map.of("success",true);}
 @PostMapping("/{id}/disable") public Map<String,Boolean> disable(@PathVariable String id){service.disable(id);return Map.of("success",true);}
 @PostMapping("/{id}/run") public Map<String,Boolean> run(@PathVariable String id){service.runNow(id);return Map.of("success",true);}
 @PostMapping("/runs/{id}/cancel") public Map<String,Boolean> cancel(@PathVariable String id){service.cancel(id);return Map.of("success",true);}
 @GetMapping("/runs/{id}/review")
 public ResponseEntity<LocalTaskService.Review> review(@PathVariable String id,HttpServletRequest request){
  requireLocalReview(request);
  return ResponseEntity.ok().header("Cache-Control","no-store").header("Cross-Origin-Resource-Policy","same-origin").body(service.review(id));
 }
 @PostMapping("/runs/{id}/accept")
 public ResponseEntity<Map<String,Object>> accept(@PathVariable String id,
     @RequestHeader(name="X-AIBOT-Review-Token",required=false) String token,
     @RequestBody LocalTaskService.Acceptance acceptance,HttpServletRequest request){
  requireLocalReview(request);
  return ResponseEntity.ok().header("Cache-Control","no-store").body(Map.of("success",true,"artifactId",service.accept(id,token,acceptance)));
 }
 static void requireLocalReview(HttpServletRequest request){
  boolean allowed=Set.of("127.0.0.1","::1","0:0:0:0:0:0:0:1").contains(request.getRemoteAddr())
      && Set.of("localhost","127.0.0.1","[::1]","::1").contains(request.getServerName().toLowerCase(Locale.ROOT));
  String site=request.getHeader("Sec-Fetch-Site");
  if(site!=null&&!Set.of("same-origin","none").contains(site))allowed=false;
  String origin=request.getHeader("Origin");
  if(origin!=null){
   try{
    URI uri=URI.create(origin);
    int port=uri.getPort()==-1?("https".equals(uri.getScheme())?443:80):uri.getPort();
    allowed&=request.getScheme().equals(uri.getScheme())&&request.getServerName().equalsIgnoreCase(uri.getHost())
        &&request.getServerPort()==port&&uri.getUserInfo()==null&&uri.getRawPath()!=null&&uri.getRawPath().isEmpty()
        &&uri.getRawQuery()==null&&uri.getRawFragment()==null;
   }catch(IllegalArgumentException invalid){allowed=false;}
  }
  if(!allowed)throw new ResponseStatusException(HttpStatus.FORBIDDEN,"仅允许 AIBOT 本地同源会话验收任务");
 }
 @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<Map<String,String>> error(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",Objects.toString(e.getReason(),"操作失败")));}
}
