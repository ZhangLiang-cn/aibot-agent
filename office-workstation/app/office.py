from pathlib import Path
from decimal import Decimal, InvalidOperation
from collections import Counter
import csv, io, json, re, zipfile
from . import ocr_runtime
from docx import Document
from openpyxl import Workbook, load_workbook
from openpyxl.styles import Font, PatternFill
from pptx import Presentation
from pypdf import PdfReader

TEXT={'.txt','.md','.csv','.json','.log','.xml','.py','.js','.ts','.java','.sql'}
FORMATS=TEXT|{'.docx','.xlsx','.pptx','.pdf','.png','.jpg','.jpeg','.zip'}
def guard_zip(path):
    with zipfile.ZipFile(path) as a:
        files=a.infolist()
        if len(files)>1800 or sum(x.file_size for x in files)>80_000_000: raise ValueError('压缩内容超出安全限制')
        if any(x.flag_bits&1 for x in files): raise ValueError('不支持加密压缩文件')
        return files
def bounded(rows):
    return [(str(i),str(t)[:16000]) for i,t in rows if str(t).strip()][:250]
def ocr(path):
    if not ocr_runtime.available(): raise ValueError('没有可用的本机 OCR 引擎')
    return ocr_runtime.extract(path).get(0,'')
def extract(path):
    s=path.suffix.lower()
    if s not in FORMATS: raise ValueError('此文件类型不支持解析')
    if s in {'.docx','.xlsx','.pptx','.zip'}: files=guard_zip(path)
    if s=='.zip': return bounded((f'文件 {i}',x.filename) for i,x in enumerate(files,1) if not x.is_dir())
    if s in TEXT:
        # Text import is disk-backed. Scan up to 32 MiB of readable text for
        # indexing; the whole original remains available for download/skills.
        with path.open('rb') as src:
            raw=src.read(32*1024*1024)
        import codecs
        try:t=codecs.getincrementaldecoder('utf-8-sig')().decode(raw,final=False)
        except UnicodeError:t=codecs.getincrementaldecoder('gb18030')().decode(raw,final=False)
        if '\0' in t:raise ValueError('文件被保存，但不是可解析的纯文本')
        lines=t.splitlines()
        return [(f'第 {i+1} 行起', '\n'.join(lines[i:i+24])[:12000])
                for i in range(0,min(len(lines),120000),24) if any(z.strip() for z in lines[i:i+24])]
    if s=='.docx':
        d=Document(path)
        return bounded([(f'段落 {i}',x.text) for i,x in enumerate(d.paragraphs[:200],1)]+[(f'表格 {j} 行 {i}',' | '.join(c.text for c in x.cells[:40])) for j,t in enumerate(d.tables[:10],1) for i,x in enumerate(t.rows[:80],1)])
    if s=='.xlsx':
        w=load_workbook(path,read_only=True,data_only=True,keep_links=False)
        try: return bounded((f'{sh.title} · 行 {i}',' | '.join('' if c is None else str(c) for c in row)) for sh in w.worksheets[:12] for i,row in enumerate(sh.iter_rows(max_col=min(sh.max_column or 24,24),max_row=min(sh.max_row or 200,200),values_only=True),1))
        finally: w.close()
    if s=='.pptx':
        return bounded((f'幻灯片 {i}','\n'.join(sh.text for sh in slide.shapes if sh.has_text_frame)) for i,slide in enumerate(Presentation(path).slides,1))
    if s=='.pdf':
        pdf=PdfReader(path)
        if pdf.is_encrypted: raise ValueError('请先解密 PDF 再导入')
        rows=[p.extract_text() or '' for p in pdf.pages[:80]]
        blank=[i for i,text in enumerate(rows[:8]) if not text.strip()]
        if blank and ocr_runtime.available():
            try:
                recognized=ocr_runtime.extract(path,blank)
            except ValueError:
                # Retain extracted searchable text from mixed PDFs even if a
                # scanned page could not be read; a pure scan reports failure.
                if not any(t.strip() for t in rows):raise
                recognized={}
            for i,text in recognized.items():
                if 0<=i<len(rows) and not rows[i].strip(): rows[i]=text
        return bounded((f'第 {i} 页',text) for i,text in enumerate(rows,1))
    return bounded([('图片 OCR',ocr(path))])

def table(path):
    if path.suffix.lower()=='.csv':
        b=path.read_bytes()
        try: s=b.decode('utf-8-sig')
        except UnicodeError: s=b.decode('gb18030')
        from itertools import islice
        rows=[r[:40] for r in islice(csv.reader(io.StringIO(s)),5001)]
    elif path.suffix.lower()=='.xlsx':
        guard_zip(path); w=load_workbook(path,read_only=True,data_only=True,keep_links=False)
        try: rows=list(w.active.iter_rows(max_row=min(w.active.max_row or 5001,5001),max_col=min(w.active.max_column or 40,40),values_only=True))
        finally: w.close()
    else: raise ValueError('请上传 CSV 或 XLSX 文件')
    if not rows or not any(x is not None and x!='' for x in rows[0]): raise ValueError('首行必须有列名')
    hdr=[str(x) if x not in ('',None) else f'列{i}' for i,x in enumerate(rows[0],1)]
    if len(hdr)!=len(set(hdr)): raise ValueError('首行列名不能重复')
    data=[list(row)+[None]*max(0,len(hdr)-len(row)) for row in rows[1:] if any(x not in ('',None) for x in row)]
    return hdr,[r[:len(hdr)] for r in data]
def summaries(hdr,rows):
    result=[]
    for i,h in enumerate(hdr):
        vals=[r[i] for r in rows if r[i] not in ('',None)]
        nums=[]
        if not any(k in h.lower() for k in ['id','编号','手机','邮编','日期','账号']):
            for v in vals:
                s=str(v).strip().replace(',','').removeprefix('¥').removeprefix('￥')
                if re.fullmatch(r'-?(?:0|[1-9]\d{0,13})(?:\.\d{1,8})?',s): nums.append(Decimal(s))
        good=bool(nums) and len(nums)==len(vals)
        result.append([h,len(vals),len(rows)-len(vals),len(nums),sum(nums) if good else None,(sum(nums)/len(nums)).quantize(Decimal('.01')) if good else None])
    return result

FIELD={
'供应商':r'(?:供应商|乙方|承包方)[：:]\s*([^\n；;|]+)',
'合同金额':r'(?:合同总金额|合同金额|含税金额|合同总价)[：:]\s*(?:人民币\s*)?[¥￥]?\s*([\d,]+(?:\.\d{1,2})?)\s*(万元|万|元)?',
'签订日期':r'(?:签订日期|签署日期|签约日期)[：:]\s*(\d{4})[-年/.](\d{1,2})[-月/.](\d{1,2})日?',
'合同编号':r'(?:合同编号|合同号)[：:]\s*([^\n；;|\s]+)'}
def contract(label,chunks):
    from datetime import date
    row=[label]; refs=[]
    for field,reg in FIELD.items():
        found=[]
        for pos,txt in chunks:
            for m in re.finditer(reg,txt):
                val=m[1].strip()
                if field=='合同金额': val=Decimal(val.replace(',',''))*(10000 if m[2] in ('万元','万') else 1)
                if field=='签订日期':
                    try: val=date(*map(int,m.groups())).isoformat()
                    except ValueError: continue
                if val not in [v for v,_ in found]: found.append((val,pos))
        row.append(found[0][0] if len(found)==1 else None)
        refs.append(field+'：'+(found[0][1] if len(found)==1 else '多值冲突，需核对' if found else '未匹配'))
    return row+['；'.join(refs)]
def safe_cells(sheet,row):
    sheet.append(row)
    for c in sheet[sheet.max_row]:
        if isinstance(c.value,str): c.data_type='s'
def excel(path,hdr,rows,secondary=None):
    w=Workbook(); s=w.active; s.title='明细'
    def add(sh,head,data):
        safe_cells(sh,head)
        for r in data: safe_cells(sh,r)
        for c in sh[1]: c.fill=PatternFill('solid',fgColor='233A60');c.font=Font(bold=True,color='FFFFFF')
        sh.freeze_panes='A2';sh.auto_filter.ref=sh.dimensions
        for col in sh.columns: sh.column_dimensions[col[0].column_letter].width=24
    add(s,hdr,rows)
    if secondary: add(w.create_sheet('统计'),*secondary)
    w.save(path)
def word(path,title,body):
    d=Document(); d.add_heading(title,0)
    for p in body.splitlines():
        if p.strip(): d.add_paragraph(p.strip()[:16000])
    d.save(path)
def slides(path,title,body):
    d=Presentation()
    slide=d.slides.add_slide(d.slide_layouts[0]);slide.shapes.title.text=title
    slide.placeholders[1].text='AIBOT 智能工作站'
    blocks=[x.strip() for x in body.splitlines() if x.strip()]
    for start in range(0,min(40,len(blocks)),4):
        s=d.slides.add_slide(d.slide_layouts[1]);s.shapes.title.text=f'内容 {start//4+1:02}'
        s.placeholders[1].text='\n'.join(x[:170] for x in blocks[start:start+4])
    d.save(path)
def validate(path):
    s=path.suffix
    if s=='.docx':
        d=Document(path)
        if not (any(p.text.strip() for p in d.paragraphs) or any(c.text.strip() for t in d.tables for r in t.rows for c in r.cells) or len(d.inline_shapes)):
            raise ValueError('Word 产物没有可复读的内容。')
    elif s=='.xlsx':
        w=load_workbook(path,read_only=True); assert all(sh.max_row>=1 and sh.max_column>=1 for sh in w);w.close()
    elif s=='.pptx': assert len(Presentation(path).slides)>=1
    elif s=='.pdf': assert len(PdfReader(path).pages)>0
    elif s=='.zip':
        with zipfile.ZipFile(path) as z: assert z.namelist() and z.testzip() is None
    elif s=='.json': json.loads(path.read_text())
    elif s in {'.png','.webp','.jpg','.jpeg'}:
        from PIL import Image
        with Image.open(path) as image:image.verify()
    elif s in {'.doc','.xls','.ppt'}:
        with path.open('rb') as fp: assert fp.read(8)==bytes.fromhex('D0CF11E0A1B11AE1')
    else: assert path.read_text().strip()
