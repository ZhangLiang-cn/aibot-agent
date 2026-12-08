"""Locally adapted office writing tools. No downloads, models, HTML execution or custom code."""
from email import policy
from email.parser import BytesParser
from pathlib import Path
import sys
import zipfile

BASE = Path(__file__).resolve().parents[1]
PACKED = BASE/'office-text-runtime'
DEV = BASE/'build'/'office-text-linux'
local_deps = PACKED if PACKED.is_dir() else DEV
if (local_deps/'.aibot-ready').is_file():
    sys.path.append(str(local_deps))


def _check_ooxml(path):
    with zipfile.ZipFile(path) as z:
        files = z.infolist()
        if len(files)>2500 or sum(x.file_size for x in files)>140_000_000:
            raise ValueError('Office 文档解压后太大，请分拆成较小文件再试。')


def _markdown(html):
    from bs4 import BeautifulSoup
    from markdownify import markdownify
    doc = BeautifulSoup(html, 'html.parser')
    for node in doc.find_all(('script','style','template','object','iframe','embed','form','head','svg','math','video','audio','link','meta','noscript')):
        node.decompose()
    for node in doc.find_all('img'):
        node.replace_with(node.get('alt') or '')
    # Only readability and structure are carried into the Markdown. Do not
    # retain data URIs, clickable links, references or event handler attributes.
    for node in doc.find_all(True):
        node.attrs = {}
    return markdownify(str(doc.body or doc), heading_style='ATX').strip()


def markdown(paths, opts, out):
    path=paths[0]
    notices=[]
    if path.suffix.lower()=='.docx':
        import mammoth
        _check_ooxml(path)
        with path.open('rb') as f:
            result=mammoth.convert_to_html(f, external_file_access=False,
                convert_image=mammoth.images.img_element(lambda image: {}))
        html=result.value
        notices=result.messages
    else:
        if path.stat().st_size>8_000_000:
            raise ValueError('网页文件超过 8 MB，请先拆分。')
        html=path.read_bytes()
    text=_markdown(html)
    if not text:raise ValueError('文件没有可转换的正文。')
    (out/'文档转Markdown.md').write_text(text+'\n', encoding='utf-8')
    return {'message':f'已导出 {len(text)} 字符；不包含网页脚本、外部链接和嵌入资源。' + (f' 原版转换器标记 {len(notices)} 项格式提示。' if notices else '')}


def slide_outline(paths, opts, out):
    from pptx import Presentation
    _check_ooxml(paths[0])
    p=Presentation(paths[0])
    if len(p.slides)>180:
        raise ValueError('讲稿一次最多处理 180 页。')
    lines=['# 演示文稿提纲','']
    notes=0
    for idx,slide in enumerate(p.slides,1):
        lines += [f'## 第 {idx} 页','']
        for shape in slide.shapes:
            if shape.has_text_frame:
                for paragraph in shape.text_frame.paragraphs:
                    text=paragraph.text.strip()
                    if text: lines.extend(['- '+text,''])
            elif shape.has_table:
                for row in shape.table.rows:
                    values=[cell.text.strip() for cell in row.cells]
                    if any(values):lines.append(' · '.join(values))
                lines.append('')
        if slide.has_notes_slide and (frame:=slide.notes_slide.notes_text_frame):
            if value:=frame.text.strip():
                notes+=1;lines+=['演讲者备注：',value,'']
    if len(lines)<=2:raise ValueError('文件没有幻灯片。')
    (out/'演示提纲.md').write_text('\n'.join(lines),encoding='utf-8')
    return {'message':f'已整理 {len(p.slides)} 页提纲，提取 {notes} 页演讲者备注；不提取图片和动画。'}


def read_eml(paths, opts, out):
    path=paths[0]
    if path.stat().st_size>12_000_000:raise ValueError('邮件超过 12 MB，请先移除附件。')
    with path.open('rb') as f:
        mail=BytesParser(policy=policy.default).parse(f)
    part=mail.get_body(preferencelist=('plain','html'))
    if part is None:raise ValueError('找不到邮件的文字正文。')
    body=part.get_content()
    if not isinstance(body,str):raise ValueError('邮件正文不是可读文本。')
    text=_markdown(body) if part.get_content_subtype()=='html' else body.strip()
    if not text:raise ValueError('邮件正文为空。')
    header='\n'.join(f'{zh}：{mail.get(key, "")}' for zh,key in [('主题','Subject'),('发件人','From'),('收件人','To'),('日期','Date')])
    (out/'邮件正文.txt').write_text(header+'\n\n'+text+'\n',encoding='utf-8')
    return {'message':'已提取邮件头与正文；未连接邮箱、加载外部图片或展开附件。'}


def scan_text(paths, opts, out):
    from . import ocr_runtime
    from .office_plugins import requested_pages, security_read_pdf
    path=paths[0]
    pdf_mode=path.suffix.lower()=='.pdf'
    if pdf_mode:
        reader=security_read_pdf(path)
        selected=requested_pages(opts.get('pages'),len(reader.pages),8)
        text={i:reader.pages[i].extract_text() or '' for i in selected}
        blank=[i for i,v in text.items() if not v.strip()]
        if blank:
            if not ocr_runtime.available():raise ValueError('本地 OCR 组件未就绪。')
            text.update(ocr_runtime.extract(path,blank))
    else:
        if str(opts.get('pages','')).strip():raise ValueError('图片不需要页码。')
        if not ocr_runtime.available():raise ValueError('本地 OCR 组件未就绪。')
        selected=[0]
        text=ocr_runtime.extract(path)
    readable=[i for i in selected if text.get(i,'').strip()]
    if not readable:raise ValueError('没有读到文字，请确认扫描清晰、方向正确。')
    data='\n\n'.join((f'【第 {i+1} 页】\n' if pdf_mode else '')+
         (text.get(i,'').strip() or '（未读出文字，请对照原件复核）') for i in selected)
    (out/'OCR文字稿.txt').write_text(data+'\n',encoding='utf-8')
    return {'message':f'已离线输出 {len(readable)}/{len(selected)} 页文字；请对照原件核对数字、人名和证件字段。'}


def registry():
    return [
        (dict(id='doc-markdown',name='Word / HTML 转 Markdown',description='保留标题、表格与列表的文字结构，移除可执行内容和外部资源。',
           category='文档',engine='Mammoth / python-markdownify',source_url='https://github.com/mwilliamson/python-mammoth',license='BSD-2-Clause / MIT',extensions=['.docx','.html','.htm'],min_files=1,max_files=1,options=[]),markdown),
        (dict(id='slides-outline',name='PPT 提纲与演讲备注',description='逐页提取 PowerPoint 文本、表格和演讲备注，保存为 Markdown。',
           category='文档',engine='python-pptx',source_url='https://github.com/scanny/python-pptx',license='MIT',extensions=['.pptx'],min_files=1,max_files=1,options=[]),slide_outline),
        (dict(id='eml-text',name='邮件正文提取',description='离线读取 EML 的正文和基本邮件头，不执行附件、不联网。',
           category='文档',engine='Python email / python-markdownify',source_url='https://github.com/matthewwithanm/python-markdownify',license='PSF / MIT',extensions=['.eml'],min_files=1,max_files=1,options=[]),read_eml),
        (dict(id='offline-ocr',name='中文 OCR 文字提取',description='读取图片和扫描 PDF；每次最多 8 页，可指定页码。',
           category='OCR',engine='RapidOCR / Tesseract / PDFium',source_url='https://github.com/RapidAI/RapidOCR',license='Apache-2.0 / BSD-3-Clause',extensions=['.pdf','.png','.jpg','.jpeg'],min_files=1,max_files=1,
           options=[{'key':'pages','type':'text','label':'PDF 页码（可选）','placeholder':'例如 1,3-5；图片留空'}]),scan_text),
    ]
