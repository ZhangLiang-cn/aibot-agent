package io.aibot.agent.chat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GroundedDateGuardTest {
    private static final String START="根据内部记录回答是否已确定系统上线时间。记录只写了：";
    private static final String END="。没有记录的内容明确说未提供，不猜日期。";
    @Test void rejectsUnsupportedDateOnlyForScopedRequest(){
        var absent=START+"测试已结束，验收还在准备"+END;
        assertNotNull(GroundedDateGuard.abstention(absent,true,false,true));
        assertNull(GroundedDateGuard.abstention(absent,false,false,true));
        assertNull(GroundedDateGuard.abstention(absent,true,false,false));
        assertNull(GroundedDateGuard.abstention("预计这个产品什么时候上线？",true,false,true));
        assertNotNull(GroundedDateGuard.unsupportedInlineDate("请核对交付日期。记录仅包含：测试已经结束，等待签字。不要猜测日期。"));
    }
    @Test void neverAbstainsOnExplicitDateOrRecognizedTimeHint(){
        for(var record:new String[]{"上线计划为2036年12月15日","拟于下周发布","验收窗口为2028-05-07","2027年3月只讨论了成本，实际交付日期仍需复核","原计划圣诞发布"})
            assertNull(GroundedDateGuard.abstention(START+record+END,true,false,true));
    }
    @Test void explicitUnreadableSourceErrorIsVisible(){
        assertNotNull(GroundedDateGuard.abstention("仅依据所选附件回答价格。",false,true,true));
        assertNull(GroundedDateGuard.abstention("给我建议",false,true,true));
    }
}
