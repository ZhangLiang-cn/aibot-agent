package io.aibot.agent.chat;

import tools.jackson.databind.JsonNode;

/** One OpenAI-compatible SSE round. The provider's terminator and finish reason are both required. */
final class StreamOutcome {
    private String reason;
    private boolean done;

    JsonNode delta(JsonNode event){
        if(event==null||!event.isObject()||!event.path("choices").isArray())throw failure("protocol");
        JsonNode choices=event.path("choices");
        if(choices.isEmpty())return null; // Usage-only notification.
        if(reason!=null||choices.size()!=1||!choices.path(0).isObject())throw failure("protocol");
        JsonNode choice=choices.path(0);
        JsonNode finish=choice.path("finish_reason");
        if(!finish.isMissingNode()&&!finish.isNull()){
            if(!finish.isString())throw failure("protocol");
            String next=finish.asString();
            if("length".equals(next)||"content_filter".equals(next))throw failure(next);
            if(!"stop".equals(next)&&!"tool_calls".equals(next))throw failure("protocol");
            reason=next;
        }
        JsonNode delta=choice.path("delta");
        if(!delta.isObject()&&(reason==null||(!delta.isNull()&&!delta.isMissingNode())))throw failure("protocol");
        return delta;
    }
    void markDone(){done=true;}
    void requireSuccess(boolean bufferedTools){
        if(!done||reason==null||bufferedTools!="tool_calls".equals(reason))throw failure("protocol");
    }
    private static Failure failure(String problem){return new Failure(problem);}
    static final class Failure extends RuntimeException{
        private final String problem;
        Failure(String problem){
            super(switch(problem){
                case "length" -> "模型输出达到长度上限，回复未完整生成，未保存为正式回复。";
                case "content_filter" -> "模型服务拦截了本轮回复，未保存为正式回复。";
                default -> "模型回复流未正常完成，未保存为正式回复。请重试或检查模型接口。";
            });
            this.problem=problem;
        }
        String problem(){return problem;}
    }
}
