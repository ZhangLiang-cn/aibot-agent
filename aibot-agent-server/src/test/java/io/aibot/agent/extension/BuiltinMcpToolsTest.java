package io.aibot.agent.extension;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import tools.jackson.databind.ObjectMapper;
class BuiltinMcpToolsTest {
 @Test void builtinTextToolsReturnRealResults(){
    var mapper=new ObjectMapper();var tools=new BuiltinMcpTools(mapper);
    assertTrue(tools.call("text_stats",mapper.readTree("{\"text\":\"abc\"}")).toString().contains("字符数：3"));
    assertTrue(tools.call("sha256",mapper.readTree("{\"text\":\"abc\"}")).toString().contains("ba7816bf8f01cfea414140de5dae2223"));
 }
}
