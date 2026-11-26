package io.aibot.agent.extension;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.util.zip.*;
import org.springframework.web.server.ResponseStatusException;
class ExtensionControllerTest {
    byte[] zip(String name,String content)throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var out=new ZipOutputStream(bytes)){out.putNextEntry(new ZipEntry(name));out.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();}
        return bytes.toByteArray();
    }
    @Test void readsSkillText()throws Exception{assertEquals("内容",ExtensionController.readZip(new ByteArrayInputStream(zip("demo/SKILL.md","内容"))).get("demo/SKILL.md"));}
    @Test void rejectsTraversal()throws Exception{assertThrows(ResponseStatusException.class,()->ExtensionController.readZip(new ByteArrayInputStream(zip("../SKILL.md","x"))));}
    @Test void neverReadsScripts()throws Exception{assertTrue(ExtensionController.readZip(new ByteArrayInputStream(zip("run.ps1","x"))).isEmpty());}
}
