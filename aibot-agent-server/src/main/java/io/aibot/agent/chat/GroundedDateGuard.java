package io.aibot.agent.chat;

import java.util.regex.Pattern;

/** Only explicit "do not invent" source requests are eligible; never checks arbitrary world facts. */
public final class GroundedDateGuard {
    private GroundedDateGuard(){}
    private static final Pattern STRICT_DATE=Pattern.compile("(?:不(?:得|要)?(?:猜|编造|推测)(?:测)?日期|无(?:日期|记录)则(?:说|回复|说明)(?:未知|未提供))");
    private static final Pattern ASK_DATE=Pattern.compile("(?:上线|交付|发布|验收).{0,6}(?:日期|时间|什么时候|哪天)|(?:日期|时间|什么时候|哪天).{0,6}(?:上线|交付|发布|验收)");
    private static final Pattern RECORD=Pattern.compile("(?:内部)?记录(?:只写了|仅写了|只记录了|仅记录了|仅包含|内容仅为)\\s*[:：]\\s*");
    private static final Pattern CLOSE=Pattern.compile("(?:没有记录的内容|未记录则|无日期则|不要猜(?:测)?日期|不猜日期|不得(?:猜|猜测|编造)日期)");
    private static final Pattern POSSIBLE_DATE=Pattern.compile("[0-9０-９]{1,4}\\s*(?:年|月|日|号|周|天)|[0-9０-９]{1,4}\\s*[-/.]\\s*[0-9０-９]{1,2}|[一二两三四五六七八九十〇零廿]+[年月日号周天]|(?:今|明|昨|后|前)(?:天|日|年)|(?:上|下|本)(?:周|月|季度|年)|周[一二三四五六日天]|星期|月[初中末底]|年底|季度末|工作日|清明|元旦|春节|国庆|圣诞|元宵|端午|中秋");
    private static final Pattern ATTACHMENT_ONLY=Pattern.compile("(?:只|仅)(?:按|依据|根据|使用|引用)(?:当前|选中|已选|所选|上传的)?附件");
    static String abstention(String message,boolean noAttachments,boolean unreadableAttachments,boolean noConnectors){
        if(!noConnectors)return null;
        if(unreadableAttachments&&ATTACHMENT_ONLY.matcher(message).find())
            return "所选附件没有可读取文本，无法仅根据附件确认答案。";
        return noAttachments?unsupportedInlineDate(message):null;
    }

    /** No external facts, tools, or model calls; deterministic for explicitly scoped records only. */
    public static String unsupportedInlineDate(String message){
        if(message==null||!STRICT_DATE.matcher(message).find()||!ASK_DATE.matcher(message).find())return null;
        var start=RECORD.matcher(message);
        if(!start.find())return null;
        var end=CLOSE.matcher(message).region(start.end(),message.length());
        if(!end.find())return null;
        String record=message.substring(start.end(),end.start()).strip();
        if(record.isBlank()||record.length()>1000||POSSIBLE_DATE.matcher(message).find())return null;
        return "仅凭所给记录，无法确定明确日期。";
    }
}
