"""Allowlisted, offline office operations. No shell, dynamic plug-in loading, or URLs."""
from __future__ import annotations

import csv
import difflib
import io
import itertools
import json
import math
import re
import subprocess
import sys
import shutil
import threading
import warnings
import zipfile
from contextlib import closing
from datetime import date, datetime
from pathlib import Path
from uuid import uuid4

from docx import Document
from fastapi import HTTPException
from fastapi.responses import FileResponse
from openpyxl import load_workbook
from PIL import Image, ImageOps
from pydantic import BaseModel, ConfigDict, Field
from pypdf import PdfReader, PdfWriter
from pypdf.errors import PyPdfError

MAX_INPUT, MAX_OUTPUT = 80_000_000, 128_000_000
MAX_PAGES, MAX_RENDER, PIXELS = 500, 40, 12_000_000
MAX_ROWS, MAX_COLS, MAX_CELL = 5000, 100, 2000
MAX_WORD_LINES = 3000
SLOTS = threading.BoundedSemaphore(2)
# Avoid carrying interactive page actions and annotation objects into generated PDFs.
EXCLUDED_PAGE_KEYS = ('/AA', '/A', '/Annots', '/Metadata', '/PieceInfo', '/PresSteps')
ENGINES = {
    'pypdf': ('https://github.com/py-pdf/pypdf', 'BSD-3-Clause'),
    'PDFium / Pillow': ('https://github.com/pypdfium2-team/pypdfium2', 'Apache-2.0 OR BSD-3-Clause; Pillow HPND; PDFium BSD-3-Clause'),
    'Pillow': ('https://github.com/python-pillow/Pillow', 'HPND'),
    'csv / openpyxl': ('https://foss.heptapod.net/openpyxl/openpyxl', 'Python PSF / MIT'),
    'python-docx / difflib': ('https://github.com/python-openxml/python-docx', 'MIT / Python PSF'),
}
PDF = ['.pdf']
IMAGE = ['.png','.jpg','.jpeg','.webp','.bmp','.tif','.tiff']
TABULAR = ['.csv','.tsv','.xlsx']
WORD = ['.docx']
PAGE_OPT = {'key':'pages','label':'页码（留空为全部）','type':'text','placeholder':'例如 1,3-5'}
ROTATE_OPT = {'key':'degrees','label':'顺时针旋转','type':'select','choices':[{'value':'90','label':'90°'},{'value':'180','label':'180°'},{'value':'270','label':'270°'}]}
DPI_OPT = {'key':'quality','label':'渲染精度','type':'select','choices':[{'value':'144','label':'清晰（144 DPI）'},{'value':'96','label':'标准（96 DPI）'},{'value':'216','label':'高清（216 DPI）'}]}
KEY_OPT = {'key':'key','label':'对齐键（可选）','type':'text','placeholder':'填写两表共有的唯一列名；空白按行号'}

def meta(id, name, description, category, engine, extensions, min_files=1, max_files=1, options=()):
    source_url, license = ENGINES[engine]
    return dict(id=id,name=name,description=description,category=category,engine=engine,source_url=source_url,
                license=license,extensions=extensions,min_files=min_files,max_files=max_files,options=list(options))

class Job(BaseModel):
    model_config = ConfigDict(extra='forbid')
    operation: str = Field(min_length=1,max_length=60)
    project: str = Field(min_length=1,max_length=100)
    sources: list[str] = Field(min_length=1,max_length=20)
    options: dict[str,str|int] = Field(default_factory=dict,max_length=12)

def requested_pages(raw, count, cap=MAX_PAGES):
    text = str(raw or '').strip().replace('，',',').replace('－','-').replace('–','-')
    if not text:
        if count>cap: raise ValueError(f'请指定页码，本工具单次最多处理 {cap} 页。')
        return list(range(count))
    pages=[]
    for part in text.split(','):
        m=re.fullmatch(r'\s*([1-9][0-9]{0,5})\s*(?:-\s*([1-9][0-9]{0,5})\s*)?',part)
        if not m: raise ValueError('页码请使用 1,3-5 这样的格式。')
        a,b=int(m[1]),int(m[2] or m[1])
        if not 1<=a<=b<=count: raise ValueError(f'页码超出范围（共 {count} 页），区间也不能倒序。')
        if len(pages)+(b-a+1)>cap: raise ValueError(f'本工具单次最多处理 {cap} 页。')
        pages.extend(range(a-1,b))
    if len(set(pages))!=len(pages): raise ValueError('请选择不重复的页码。')
    return pages

def security_read_pdf(path):
    with path.open('rb') as f:
        if not f.read(1024).lstrip().startswith(b'%PDF-'): raise ValueError('文件不是可识别的 PDF。')
    reader=PdfReader(path)
    if reader.is_encrypted: raise ValueError('不处理加密 PDF；请先在可信工具中解锁副本。')
    size=len(reader.pages)
    if not 1<=size<=MAX_PAGES: raise ValueError(f'接受 1 到 {MAX_PAGES} 页的 PDF。')
    return reader

def pdf_writer(reader, pages, target, *, rotate=0, compress=False):
    w=PdfWriter()
    for i in pages:
        p=w.add_page(reader.pages[i],excluded_keys=EXCLUDED_PAGE_KEYS)
        if rotate: p.rotate(rotate)
        if compress: p.compress_content_streams(level=9)
    if compress: w.compress_identical_objects(remove_duplicates=True,remove_unreferenced=True)
    with target.open('wb') as fp: w.write(fp)

def pdf_extract(paths, opts, out):
    r=security_read_pdf(paths[0]); ids=requested_pages(opts.get('pages'),len(r.pages))
    pdf_writer(r,ids,out/'提取页面.pdf')
    return {'message':f'已按选择顺序提取 {len(ids)} 页。','pages':[i+1 for i in ids]}

def pdf_rotate(paths, opts, out):
    r=security_read_pdf(paths[0]); degrees=enum(opts,'degrees',('90','180','270'))
    ids=set(requested_pages(opts.get('pages'),len(r.pages)))
    w=PdfWriter()
    for i in range(len(r.pages)):
        p=w.add_page(r.pages[i],excluded_keys=EXCLUDED_PAGE_KEYS)
        if i in ids: p.rotate(degrees)
    with (out/'旋转结果.pdf').open('wb') as f: w.write(f)
    return {'message':f'已顺时针旋转 {len(ids)} 页，角度 {degrees}°。','pages':len(ids),'degrees':degrees}

def pdf_split(paths,opts,out):
    r=security_read_pdf(paths[0]); ids=requested_pages(opts.get('pages'),len(r.pages),MAX_RENDER)
    with zipfile.ZipFile(out/'单页PDF.zip','w',zipfile.ZIP_STORED) as z:
        for i in ids:
            temp=out/'.page'
            pdf_writer(r,[i],temp)
            if z.fp.tell()+temp.stat().st_size>MAX_OUTPUT: raise ValueError('单页文件合集过大，请减少所选页数。')
            z.write(temp,f'第{i+1:03d}页.pdf'); temp.unlink()
    return {'message':f'已生成 {len(ids)} 份单页 PDF。','pages':len(ids)}

def pdf_optimize(paths,opts,out):
    r=security_read_pdf(paths[0]); target=out/'优化副本.pdf'
    pdf_writer(r,range(len(r.pages)),target,compress=True)
    old=paths[0].stat().st_size; new=target.stat().st_size
    suffix='优化副本更小。' if new<old else '原件已经压缩，此副本没有缩小。'
    return {'message':f'{len(r.pages)} 页已重写。{suffix}','input_bytes':old,'output_bytes':new}

def pdf_metadata(paths,opts,out):
    r=security_read_pdf(paths[0]); info=r.metadata or {}
    report={'pages':len(r.pages),'bytes':paths[0].stat().st_size,'metadata':{k:str(v)[:1000] for k,v in info.items() if k in {'/Title','/Author','/Subject','/Keywords','/Creator','/Producer','/CreationDate','/ModDate'}}}
    dump(out/'PDF信息.json',report)
    return {'message':f'已导出 PDF 元数据和页数（{len(r.pages)} 页）。','pages':len(r.pages)}

def pdf_strip_metadata(paths,opts,out):
    r=security_read_pdf(paths[0])
    pdf_writer(r,range(len(r.pages)),out/'清理元数据的副本.pdf')
    return {'message':'已重建 PDF 并移除文档级元数据和原书签、批注。正文或图像中可能仍包含敏感信息，不属于彻底脱敏。','pages':len(r.pages)}

def enum(opts,key,allowed):
    value=str(opts.get(key) or allowed[0])
    if value not in allowed: raise ValueError('请选用列表中的参数。')
    return int(value)

def render_pdf_png(paths,opts,out):
    import pypdfium2 as pdfium
    security_read_pdf(paths[0])
    scale=enum(opts,'quality',('144','96','216'))/72
    with pdfium.PdfDocument(paths[0]) as d, zipfile.ZipFile(out/'逐页PNG.zip','w',zipfile.ZIP_STORED) as z:
        ids=requested_pages(opts.get('pages'),len(d),MAX_RENDER)
        for i in ids:
            with closing(d[i]) as p:
                w,h=p.get_size()
                if not math.isfinite(w*h) or w<=0 or h<=0 or w*scale*h*scale>PIXELS: raise ValueError('页面过大，请降低渲染精度。')
                with closing(p.render(scale=scale,may_draw_forms=False)) as bmp:
                    buf=io.BytesIO()
                    with closing(bmp.to_pil()) as im: im.save(buf,format='PNG')
                    if z.fp.tell()+buf.tell()>MAX_OUTPUT: raise ValueError('逐页图片合集过大，请减少所选页数。')
                    z.writestr(f'第{i+1:03d}页.png',buf.getvalue())
    return {'message':f'已渲染 {len(ids)} 页 PNG。','pages':len(ids)}

def pdf_png(paths,opts,out):
    # PDFium requires serial native calls inside a process. A dedicated child
    # isolates the engine from simultaneous attachment/Document Center work.
    command=[sys.executable,'-X','utf8','-c',
             'from app.office_plugins import _render_child;_render_child()',str(paths[0]),str(out),json.dumps(opts)]
    try:
        proc=subprocess.run(command,cwd=Path(__file__).resolve().parents[1],capture_output=True,text=True,
                            encoding='utf-8',errors='replace',timeout=90,
                            creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
    except subprocess.TimeoutExpired:
        raise ValueError('逐页渲染超时，请减少页数或调低渲染精度。') from None
    try: data=json.loads(proc.stdout)
    except (TypeError, ValueError): raise ValueError('PDF 渲染引擎未返回有效结果，文件可能损坏。') from None
    if proc.returncode or not isinstance(data,dict): raise ValueError('PDF 渲染引擎未正常结束。')
    if 'error' in data: raise ValueError(data['error'])
    return data


def _render_child():
    path,out,options=sys.argv[1:]
    try:
        data=render_pdf_png([Path(path)],json.loads(options),Path(out))
    except ValueError as e:
        data={'error':str(e)[:180]}
    except (PyPdfError,RuntimeError,OSError):
        data={'error':'无法渲染 PDF；请检查文件是否损坏、加密或超出工具限制。'}
    print(json.dumps(data,ensure_ascii=False))


def load_image(path):
    with warnings.catch_warnings():
        warnings.simplefilter('error',Image.DecompressionBombWarning)
        with Image.open(path) as x:
            if getattr(x,'n_frames',1)!=1: raise ValueError('请先拆分多页 TIFF 或动态图；不会静默忽略其他帧。')
            if x.width*x.height>PIXELS: raise ValueError('单张图片不能超过 1200 万像素。')
            return ImageOps.exif_transpose(x).convert('RGBA')

def images_pdf(paths,opts,out):
    with io.BytesIO() as raw:
        w=PdfWriter()
        for path in paths:
            with load_image(path) as im, Image.new('RGB',im.size,'white') as flat:
                with im.getchannel('A') as a: flat.paste(im,mask=a)
                raw.seek(0); raw.truncate()
                flat.save(raw,format='PDF',resolution=150)
                raw.seek(0)
                w.add_page(PdfReader(raw).pages[0])
        with (out/'图片合集.pdf').open('wb') as fp: w.write(fp)
    return {'message':f'已按选择顺序将 {len(paths)} 张图片合成 PDF。','pages':len(paths)}

def image_optimize(paths,opts,out):
    q=enum(opts,'quality',('82','66','92'))
    for i,path in enumerate(paths,1):
        with load_image(path) as im:
            im.thumbnail((2600,2600))
            im.save(out/f'压缩图{i:02d}.webp',format='WEBP',quality=q,method=4,exif=b'',icc_profile=b'',xmp=b'')
    return {'message':f'已处理 {len(paths)} 张图片，保留透明通道；输出 WebP，不包含原照片 EXIF。','images':len(paths)}

def check_ooxml(path):
    with zipfile.ZipFile(path) as z:
        entries=z.infolist()
        if len(entries)>3000 or sum(x.file_size for x in entries)>90_000_000 or any(x.file_size>40_000_000 for x in entries): raise ValueError('办公文档解压体积过大，请拆分后使用。')

def dump(path,payload):
    with path.open('w',encoding='utf8') as f: json.dump(payload,f,ensure_ascii=False,indent=2,allow_nan=False)

def as_cell(x):
    if x is None: return ''
    if isinstance(x,(datetime,date)): return x.isoformat()
    s=str(x)
    if len(s)>MAX_CELL: raise ValueError(f'单个表格单元格超过 {MAX_CELL} 字符，请拆分后使用。')
    return s

def bounded(rows):
    result=[]
    for row in itertools.islice(rows,MAX_ROWS+2):
        if len(row)>MAX_COLS: raise ValueError(f'表格最多支持 {MAX_COLS} 列。')
        result.append([as_cell(v) for v in row])
    if len(result)>MAX_ROWS+1: raise ValueError(f'表格最多支持 {MAX_ROWS} 行数据。')
    if not result: raise ValueError('没有可读取的表格内容。')
    return result

def table(path):
    if path.suffix=='.xlsx':
        check_ooxml(path)
        wb=load_workbook(path,read_only=True,data_only=False,keep_links=False)
        try:
            ws=wb.active
            if ws.max_column is not None and ws.max_column>MAX_COLS: raise ValueError(f'表格最多支持 {MAX_COLS} 列。')
            if ws.max_row is not None and ws.max_row>MAX_ROWS+1: raise ValueError(f'表格最多支持 {MAX_ROWS} 行数据。')
            rows=bounded(ws.iter_rows(values_only=True,max_col=ws.max_column or MAX_COLS,max_row=MAX_ROWS+2 if ws.max_row is None else ws.max_row))
            if not ws.max_row:
                while len(rows)>1 and not any(rows[-1]): rows.pop()
            sheet=ws.title
        finally: wb.close()
    else:
        last=None
        for encoding in ('utf-8-sig','gb18030'):
            try:
                with path.open('r',encoding=encoding,newline='') as fp:
                    rows=bounded(csv.reader(fp,delimiter='\t' if path.suffix=='.tsv' else ',',strict=True))
                break
            except UnicodeDecodeError as e: last=e
        else: raise ValueError('无法解码表格，请使用 UTF-8 或 GB18030。') from last
        sheet='文本表格'
    width=max(map(len,rows)); head=[v.strip() for v in rows[0]+['']*(width-len(rows[0]))]
    if not width: raise ValueError('未找到表头。')
    seen=set(); cols=[]
    for i,v in enumerate(head):
        name=v or f'列{i+1}'
        root=name; j=2
        while name in seen: name=f'{root} ({j})'; j+=1
        seen.add(name); cols.append(name)
    return sheet,cols,[dict(zip(cols,row+['']*(width-len(row)))) for row in rows[1:] if any(row)]

def table_profile(paths,opts,out):
    sheet,headers,rows=table(paths[0])
    cols=[]
    for h in headers:
        values=[row[h] for row in rows]
        filled=[v for v in values if v]
        cols.append({'column':h,'nonempty':len(filled),'blank':len(values)-len(filled),'unique':len(set(filled)),'formula_strings':sum(v.startswith('=') for v in filled)})
    dump(out/'表格体检报告.json',{'sheet':sheet,'rows':len(rows),'columns':cols})
    return {'message':f'已统计活动工作表：{len(rows)} 行、{len(cols)} 列。公式仅作为文本读取。','rows':len(rows),'columns':len(cols)}

def index_rows(rows,k,headers):
    if not k: return {str(i):r for i,r in enumerate(rows,2)}
    if k not in headers: raise ValueError('对齐键必须是两份文件的共同列名。')
    indexed={}
    for row in rows:
        value=row[k]
        if not value or value in indexed: raise ValueError('对齐键中有缺失或重复值。请改用唯一列。')
        indexed[value]=row
    return indexed

def table_compare(paths,opts,out):
    _,a,ra=table(paths[0]); _,b,rb=table(paths[1]); key=str(opts.get('key','')).strip()
    left=index_rows(ra,key,a); right=index_rows(rb,key,b)
    common=[k for k in a if k in b]; la=[k for k in a if k not in b]; lb=[k for k in b if k not in a]
    old=[k for k in left if k not in right]; new=[k for k in right if k not in left]
    count=0; examples=[]
    for k,x in left.items():
        if k not in right: continue
        y=right[k]
        for c in common:
            if x[c]!=y[c]:
                count+=1
                if len(examples)<5000:examples.append({'row':k,'column':c,'before':x[c],'after':y[c]})
    metrics={'changed_cells':count,'removed_rows':len(old),'added_rows':len(new)}
    dump(out/'表格差异.json',{'key':key or '行号','removed_columns':la,'added_columns':lb,'removed_keys':old,'added_keys':new,'changes':examples,'listed_changes':len(examples),**metrics})
    return {'message':f'差异：新增 {len(new)} 行、移除 {len(old)} 行、修改 {count} 个单元格。' + (' 报告只展示前 5000 个改动。' if count>5000 else ''), **metrics}

def word_text(path):
    check_ooxml(path)
    d=Document(path)
    if len(d.paragraphs)>MAX_WORD_LINES: raise ValueError(f'文档正文超过 {MAX_WORD_LINES} 个段落。')
    lines=[p.text.strip() for p in d.paragraphs]
    if sum(map(len,lines))>400_000: raise ValueError('文档正文过长，请拆分后再比较。')
    return [s for s in lines if s]

def word_compare(paths,opts,out):
    old=word_text(paths[0]); new=word_text(paths[1])
    ops=difflib.SequenceMatcher(None,old,new,autojunk=True).get_opcodes()
    report=[]; before=after=0
    for tag,a,b,c,d in ops:
        if tag=='equal': continue
        before+=b-a; after+=d-c
        report.append({'type':tag,'before_from':a+1 if b>a else None,'after_from':c+1 if d>c else None,'before':old[a:b],'after':new[c:d]})
    dump(out/'Word正文差异.json',{'scope':'非空正文段落，不比较表格、修订记录、样式和图像。','changes':report})
    return {'message':f'比较了两个 Word 文件的正文段落。原段落移除或替换 {before} 处，新段落添加或替换 {after} 处。','before_changes':before,'after_changes':after}

TOOLS=[
 (meta('pdf-extract','PDF 提取指定页','输入页码或范围，按选择顺序生成可读 PDF。保留页面内容，不保留互动批注。','PDF','pypdf',PDF,options=[PAGE_OPT]),pdf_extract),
 (meta('pdf-rotate','PDF 旋转','顺时针旋转指定页面，未选择则旋转全部。','PDF','pypdf',PDF,options=[PAGE_OPT,ROTATE_OPT]),pdf_rotate),
 (meta('pdf-split','PDF 拆成单页','每个所选页面生成独立 PDF，打包 ZIP；最多 40 页。','PDF','pypdf',PDF,options=[PAGE_OPT]),pdf_split),
 (meta('pdf-optimize','PDF 结构压缩','合并重复对象、重压内容流，并报告实际大小；不降低图片分辨率。','PDF','pypdf',PDF),pdf_optimize),
 (meta('pdf-info','PDF 信息与元数据','输出页数、作者、标题、日期及体积的本地报告。','PDF','pypdf',PDF),pdf_metadata),
 (meta('pdf-strip-metadata','PDF 移除文档元数据','移除常见元数据、批注和书签。不对正文、资源或图像做脱敏。','PDF','pypdf',PDF),pdf_strip_metadata),
 (meta('pdf-png','PDF 逐页渲染 PNG','渲染所选页面，不进行 OCR；最多 40 页。','图片','PDFium / Pillow',PDF,options=[PAGE_OPT,DPI_OPT]),pdf_png),
 (meta('images-pdf','图片合成 PDF','按所选顺序将最多 20 张静态图片合并成一份文件。','图片','Pillow',IMAGE,max_files=20),images_pdf),
 (meta('image-optimize','图片压缩 WebP','生成适合共享的 WebP 副本，长边最多 2600 像素，保留透明通道、清除 EXIF。','图片','Pillow',IMAGE,max_files=20,options=[{'key':'quality','label':'图片质量','type':'select','choices':[{'value':'82','label':'均衡'},{'value':'66','label':'体积优先'},{'value':'92','label':'画质优先'}]}]),image_optimize),
 (meta('table-profile','表格数据体检','读取 CSV、TSV 或 Excel 活动工作表，统计缺失值、唯一值和公式。','表格','csv / openpyxl',TABULAR),table_profile),
 (meta('table-compare','表格对比','比对两份 CSV、TSV 或 Excel；支持按唯一列对齐。文件 1 是旧版，文件 2 是新版。','表格','csv / openpyxl',TABULAR,min_files=2,max_files=2,options=[KEY_OPT]),table_compare),
 (meta('word-compare','Word 正文对比','比对两份 DOCX 非空正文段落；不比较格式、修订、表格、页眉页脚。','文档','python-docx / difflib',WORD,min_files=2,max_files=2),word_compare),
]

def register(api,data_root,project_exists,lookup_file,original_path,*,extra=()):
    catalog={}
    for m,h in [*TOOLS,*extra]:
        if m['id'] in catalog: raise ValueError('Duplicate office tool identifier: '+m['id'])
        catalog[m['id']]=(m,h)
    root=data_root/'office-plugins'
    root.mkdir(mode=0o700,exist_ok=True)

    def get_record(run,project):
        project_exists(project)
        if not re.fullmatch(r'[0-9a-f]{32}',run): raise HTTPException(404,'找不到办公处理记录。')
        folder=root/run
        try:
            r=json.loads((folder/'manifest.json').read_text(encoding='utf8'))
            if r['project']!=project: raise ValueError
        except (OSError,KeyError,ValueError): raise HTTPException(404,'找不到办公处理记录。') from None
        return folder,r

    def response(run,r):
        return {'run':run,'operation':r['operation'],'files':[{'id':i,'name':name} for i,name in enumerate(r['files'])],'result':r['result']}

    @api.get('/office-plugins/catalog')
    def list_plugins():
        return [m for m,h in catalog.values()]

    @api.get('/office-plugins/history')
    def history(project:str):
        project_exists(project)
        runs=sorted((p for p in root.iterdir() if p.is_dir() and re.fullmatch(r'[0-9a-f]{32}',p.name)),key=lambda p:p.stat().st_mtime,reverse=True)
        entries=[]
        for f in runs:
            try: _,r=get_record(f.name,project)
            except HTTPException: continue
            entries.append(response(f.name,r))
            if len(entries)==40: break
        return entries

    @api.get('/office-plugins/{run}')
    def detail(run:str,project:str):
        _,r=get_record(run,project)
        return response(run,r)

    @api.get('/office-plugins/{run}/file/{index}')
    def download(run:str,index:int,project:str):
        folder,r=get_record(run,project)
        if not 0<=index<len(r['files']): raise HTTPException(404,'找不到处理产物。')
        name=r['files'][index]
        f=folder/'out'/name
        if Path(name).name!=name or not f.is_file() or f.is_symlink(): raise HTTPException(404,'找不到处理产物。')
        return FileResponse(f,filename=name,media_type='application/octet-stream',headers={'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'})

    @api.post('/office-plugins/run')
    def run_job(job:Job):
        project_exists(job.project)
        if job.operation not in catalog: raise HTTPException(404,'未安装该办公工具。')
        m,handler=catalog[job.operation]
        if not m['min_files']<=len(job.sources)<=m['max_files'] or len(set(job.sources))!=len(job.sources): raise HTTPException(422,'请选择正确数量且不重复的来源文件。')
        keys={o['key'] for o in m['options']}
        if not job.options.keys()<=keys or any(len(str(v))>300 for v in job.options.values()): raise HTTPException(422,'不支持该工具参数。')
        sources=[]; s=0
        for fid in job.sources:
            row=lookup_file(fid,job.project)
            if not row: raise HTTPException(404,'文件不在当前项目。')
            ext=Path(row['name']).suffix.lower(); f=original_path(row)
            if ext not in m['extensions']: raise HTTPException(422,'来源文件格式不受支持。')
            if not f.is_file() or f.is_symlink(): raise HTTPException(404,'找不到来源文件。')
            s+=f.stat().st_size
            if s>MAX_INPUT: raise HTTPException(413,'本次输入文件合计不能超过 80 MB。')
            sources.append((f,ext))
        if not SLOTS.acquire(blocking=False): raise HTTPException(409,'本地工具正忙，请稍后再试。')
        run=uuid4().hex; folder=root/run; staged=folder/'inputs'; out=folder/'out'
        try:
            staged.mkdir(parents=True); out.mkdir()
            files=[]
            for n,(f,ext) in enumerate(sources,1):
                p=staged/f'文件{n}{ext}'
                shutil.copyfile(f,p); files.append(p)
            result=handler(files,job.options,out)
            if not isinstance(result,dict): raise RuntimeError('插件输出无效。')
            refs=sorted(p.name for p in out.iterdir() if p.is_file() and not p.is_symlink() and not p.name.startswith('.'))
            if not refs or sum((out/n).stat().st_size for n in refs)>MAX_OUTPUT: raise ValueError('产物为空或体积超过 128 MB。')
            result={'ok':True,'status':'completed',**result}
            r={'project':job.project,'operation':job.operation,'files':refs,'result':result}
            manifest=folder/'manifest.tmp'
            dump(manifest,r); manifest.replace(folder/'manifest.json')
            return response(run,r)
        except ValueError as e:
            message=str(e).replace(str(folder),'任务目录')[:200]
            raise HTTPException(422,message if not isinstance(e,UnicodeError) else '文本编码或文件格式无效。') from None
        except (PyPdfError,zipfile.BadZipFile,Image.UnidentifiedImageError,Image.DecompressionBombError,Image.DecompressionBombWarning,csv.Error,RuntimeError,OSError):
            raise HTTPException(422,'无法处理该文件；请检查文件是否损坏、加密，或超出工具限制。') from None
        finally:
            shutil.rmtree(staged,ignore_errors=True)
            if not (folder/'manifest.json').exists():shutil.rmtree(folder,ignore_errors=True)
            SLOTS.release()

    return run_job
