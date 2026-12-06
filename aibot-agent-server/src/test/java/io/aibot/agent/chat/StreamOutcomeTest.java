package io.aibot.agent.chat;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class StreamOutcomeTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private void step(StreamOutcome s,String payload){s.delta(mapper.readTree(payload));}
    @Test void stopAndUsageEndWithDone(){
        var s=new StreamOutcome();
        step(s,"{\"choices\":[{\"delta\":{\"content\":\"text\"},\"finish_reason\":null}]}");
        step(s,"{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}");
        step(s,"{\"choices\":[],\"usage\":{\"total_tokens\":1}}");
        s.markDone();assertDoesNotThrow(()->s.requireSuccess(false));
    }
    @Test void cutAndFilteredAreNotCompletions(){
        for(var reason:new String[]{"length","content_filter"}){
            var s=new StreamOutcome();
            step(s,"{\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}");
            var e=assertThrows(StreamOutcome.Failure.class,()->step(s,"{\"choices\":[{\"delta\":{},\"finish_reason\":\""+reason+"\"}]}"));
            assertEquals(reason,e.problem());
        }
    }
    @Test void protocolRequiresBothTerminalSignalsAndConsistentTools(){
        var missingDone=new StreamOutcome();
        step(missingDone,"{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}");
        assertThrows(StreamOutcome.Failure.class,()->missingDone.requireSuccess(false));
        var missingReason=new StreamOutcome();
        missingReason.markDone();
        assertThrows(StreamOutcome.Failure.class,()->missingReason.requireSuccess(false));
        var tool=new StreamOutcome();
        step(tool,"{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}");
        tool.markDone();
        assertDoesNotThrow(()->tool.requireSuccess(true));
        assertThrows(StreamOutcome.Failure.class,()->tool.requireSuccess(false));
        assertThrows(StreamOutcome.Failure.class,()->step(tool,"{\"choices\":[{\"delta\":{\"content\":\"late\"}}]}"));
    }
}
