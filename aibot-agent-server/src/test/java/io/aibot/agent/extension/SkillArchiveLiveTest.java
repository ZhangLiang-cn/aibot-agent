package io.aibot.agent.extension;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;
import tools.jackson.databind.ObjectMapper;
class SkillArchiveLiveTest {
 @Test @EnabledIfEnvironmentVariable(named="AIBOT_MARKET_LIVE",matches="1")
 void downloadsRealPublicPdfSkill()throws Exception{
   var http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
   var request=HttpRequest.newBuilder(URI.create("https://api.github.com/repos/anthropics/skills/commits/main")).timeout(Duration.ofSeconds(30)).header("User-Agent","AIBOT-Agent-CI").header("Accept","application/vnd.github+json").GET().build();
   var response=http.send(request,HttpResponse.BodyHandlers.ofString());
   assertEquals(200,response.statusCode(),"GitHub API reachable");
   String commit=new ObjectMapper().readTree(response.body()).path("sha").asString("");
   var result=SkillArchive.download(http,"anthropics/skills",commit,"skills/pdf/SKILL.md");
   assertTrue(result.instructions().contains("name: pdf"));
   assertTrue(result.files()>1,"real resources, not just a prompt");
   assertTrue(result.zip().length>0);
   assertEquals(64,result.sha256().length());
   System.out.println("Verified real GitHub package: "+commit+" files="+result.files()+" zipBytes="+result.zip().length+" SHA256="+result.sha256());
 }
}
