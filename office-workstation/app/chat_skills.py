"""Chat skill selection and bounded arguments; model content is never executed."""
import re
from pathlib import Path

def wants_artifact(prompt, refs):
    if refs:
        return True
    p=prompt.strip()
    if re.match(r'^(请)?(?:问一下|解释一下|介绍一下|什么是|为什么|你能|如何|怎么|能不能解释|是否|你好|谢谢)',p) and not re.search(r'(?:并|然后|顺便)(?:请)?(?:生成|交付|制作|导出)',p):
        return False
    if re.search(r'(?:给我|帮我|请|需要)?(?:撰写|编写|拟写|起草|草拟|拟一|写一|写个|写份|写封|生成|制作|交付|导出|提炼|汇总|整理|完成|拟定|制定|总结|翻译|生成|对比|分析|排版)',p):
        return True
    return bool(re.search(r'(?:整理成|输出为|做成|给一份).{0,18}(?:报告|方案|稿|文档|表格|PPT)',p,re.I))

def has_source_text(prompt):
    lines=[x.strip() for x in prompt.splitlines() if x.strip()]
    return len(lines)>=2 and not re.search(r'(?:请|帮我|给我)?(?:写一|写份|撰写|起草|草拟|拟写|生成一|拟发|根据附件)',lines[0])

def options(meta,prompt):
    keys={o['key'] for o in meta['options']}
    out={}
    p=prompt.replace('—','-').replace('－','-').replace('至','-').replace('到','-').replace('，',',').replace('、',',')
    pages=re.search(r'(?:第\s*((?:\d+\s*页?\s*[-,]\s*(?:第\s*)?)*\d+)\s*页|页码\s*[：:]\s*([\d,\- ]+))',p)
    if 'pages' in keys and pages:
        out['pages']=re.sub(r'[第页\s]','',pages.group(1) or pages.group(2))
    if 'degrees' in keys:
        n=re.search(r'(?<!\d)(90|180|270)\s*(?:°|度)',p)
        if n:
            out['degrees']=str((360-int(n[1]))%360) if '逆时针' in p and n[1]!='180' else n[1]
        elif '逆时针' in p:out['degrees']='270'
    if 'quality' in keys:
        vals=next(o.get('choices',[]) for o in meta['options'] if o['key']=='quality')
        for item in vals:
            val=str(item['value']);label=item['label'].split('（')[0]
            if label in p or re.search(rf'(?<!\d){re.escape(val)}\s*(?:DPI|%)',p,re.I):
                out['quality']=val;break
    if 'key' in keys:
        m=re.search(r'(?:对齐列|对齐键|主键|按列)\s*[：:]?\s*[「“\x60]?([^\s，。；:：「」“”\x60]{1,60})',p)
        if m:out['key']=m[1]
    return out

def doc_format(p):
    m=re.search(r'(?:转换为|转换成|转成|转为|导出为|另存为|生成|输出)(?:一份|一个|成|为)?\s*[：:]?\s*(docx|xlsx|pptx|pdf|Word|Excel|PPT|幻灯片)',p,re.I)
    if not m:m=re.search(r'(?:转|输出)\s*(docx|xlsx|pptx|pdf|Word|Excel|PPT|幻灯片)',p,re.I)
    fmt=(m[1].lower() if m else 'docx')
    return {'word':'docx','excel':'xlsx','ppt':'pptx','幻灯片':'pptx'}.get(fmt,fmt)

def office_word(path,title,body):
    from docx import Document
    from docx.shared import Pt
    d=Document()
    style=d.styles['Normal'];style.font.name='Arial';style.font.size=Pt(11)
    d.add_heading(title,0)
    for text in body.splitlines():
        line=text.strip()
        if not line:continue
        h=re.match(r'^(#{1,5})\s+(.+)$',line)
        if h:d.add_heading(h[2].replace('**',''),min(len(h[1]),4))
        elif re.match(r'^[-*•]\s+',line):d.add_paragraph(re.sub(r'^[-*•]\s+','',line).replace('**',''),style='List Bullet')
        elif not re.fullmatch(r'[-_*=\x60]{3,}',line):d.add_paragraph(line.replace('**','').replace('\x60',''))
    if len(d.paragraphs)<2:raise ValueError('模型没有产出有效正文，未生成空白文档。')
    d.save(path)
