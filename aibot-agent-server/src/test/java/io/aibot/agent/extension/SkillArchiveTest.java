package io.aibot.agent.extension;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.util.zip.*;
import java.util.Map;
class SkillArchiveTest {
    static byte[] archive(Map<String,String> files)throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(bytes)){for(var e:files.entrySet()){zip.putNextEntry(new ZipEntry(e.getKey()));zip.write(e.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}}
        return bytes.toByteArray();
    }
    @Test void keepsAllSkillResourcesAndLicense()throws Exception{
        var result=SkillArchive.select(archive(Map.of("repo/skills/demo/SKILL.md","instructions","repo/skills/demo/scripts/run.py","print(1)","repo/LICENSE","license","repo/other/SKILL.md","unrelated")),"skills/demo/SKILL.md");
        assertEquals("instructions",result.instructions());assertEquals(3,result.files());assertEquals(64,result.sha256().length());
        try(var zip=new ZipInputStream(new ByteArrayInputStream(result.zip()))){var names=new java.util.HashSet<String>();ZipEntry entry;while((entry=zip.getNextEntry())!=null)names.add(entry.getName());assertEquals(java.util.Set.of("SKILL.md","scripts/run.py","repository-LICENSE"),names);}
    }
    @Test void rejectsMissingAndTraversal()throws Exception{
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->SkillArchive.select(archive(Map.of("repo/other.txt","x")),"skills/demo/SKILL.md"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->SkillArchive.select(archive(Map.of("repo/../SKILL.md","x")),"SKILL.md"));
    }
}
