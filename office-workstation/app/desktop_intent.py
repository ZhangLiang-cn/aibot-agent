"""Translate explicit user desktop requests into bounded, reviewable plans."""
import re
from .desktop_control import Action,DesktopError
START=r'(?:(?:请|帮我|请帮我|麻烦你)\s*)?(?:在(?:我的|本机)?电脑上\s*)?'
OPEN=r'(?:打开|启动|新建)(?:一下)?\s*(?:(?:一?个|一份|新的|空白的|空白)\s*)*记事本'
LABEL='可执行的电脑任务包括：打开记事本、在记事本输入明确的文字、切换到已打开的办公窗口。'
QUOTES={'“':'”','「':'」','『':'』','"':'"','‘':'’',"'":"'"}
def parse_text(raw):
    raw=raw.strip()
    if raw.startswith(tuple(QUOTES)):
        close=QUOTES[raw[0]]
        end=raw.find(close,1)
        if end<1:raise DesktopError('文字没有成对的引号，请把要输入的内容用引号括起来。')
        val=raw[1:end]
        tail=raw[end+1:].strip(' ，,。.!！；;')
        if tail and not re.fullmatch(r'(?:并|然后|并且)?(?:核对|检查|验证)(?:一下)?(?:写入|输入)?(?:结果|文字|是否成功)?',tail):
            raise DesktopError('还包含未能识别的后续动作，没有生成只做一半的计划。请把其他动作拆开。')
    else:
        val=raw.rstrip('。')
        if re.search(r'[,，;；]\s*(?:然后|接着|再|并|最后|顺便)',val):raise DesktopError('包含多个指令。请用引号明确要输入的正文。')
    if not val.strip() or len(val)>900:raise DesktopError('请输入 1–900 个字符的正文。')
    return val
def infer(prompt,windows,picked=''):
    p=prompt.strip()
    p=re.sub('^'+START,'',p).strip()
    m=re.fullmatch(OPEN+r'\s*(?:[，,。；;]?\s*(?:然后|并且|并|再)?\s*(?:在(?:里面|其中))?\s*(?:输入|写入|键入|打上)(?:以下(?:文字|内容)?)?\s*[:：]?\s*(.+?))?\s*[。！!]?',p,re.S)
    if m:
        if m[1]:
            text=parse_text(m[1]);return 'new-note',[Action(type='type',text=text),Action(type='verify',text=text)],None
        return 'new-note',[Action(type='focus')],None
    wanted=None
    m=re.fullmatch(r'在\s*(?:已打开的)?(?:Windows\s*)?记事本(?:窗口)?(?:中|里|内)\s*(?:输入|写入|键入|打上)(?:以下(?:文字|内容)?)?\s*[:：]?\s*(.+)',p,re.S)
    if m:
        val=parse_text(m[1]);wanted=set(['notepad.exe']);actions=[Action(type='type',text=val),Action(type='verify',text=val)]
    else:
        m=re.fullmatch(r'(?:切换到|切到|激活)(?:已打开的)?\s*(.{1,140}?)(?:\s*窗口)?[。！!]?\s*',p,re.S)
        if not m:raise DesktopError(LABEL+' 未识别的请求不会操作电脑。')
        needle=m[1].strip(' “”“”「」\'"').casefold()
        aliases={'记事本':{'notepad.exe'},'excel':{'excel.exe','et.exe'},'word':{'winword.exe','wps.exe'},'ppt':{'powerpnt.exe','wpp.exe'},'计算器':{'calc.exe','calculatorapp.exe'}}
        wanted=aliases.get(needle)
        actions=[Action(type='focus')]
    matches=[w for w in windows if (w.exe in wanted if wanted else needle in w.title.casefold())]
    if not matches:raise DesktopError('没找到匹配的已打开办公窗口。要打开新记事本，可以直接说「打开记事本」。')
    if picked:
        matches=[w for w in matches if w.identifier==picked]
        if not matches:raise DesktopError('所选窗口不再匹配，请重新发送任务。')
    if len(matches)>1:
        return '',[],[{'id':w.identifier,'title':w.title,'app':w.exe} for w in matches]
    return matches[0].identifier,actions,None
