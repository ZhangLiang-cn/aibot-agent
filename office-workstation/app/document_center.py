"""WorkStation adapter for the original byte-preserved DocumentFlow CLI.

User input never supplies CLI options, host paths, executable code, or an output
path. The original skill remains isolated in its resource directory.
"""
from __future__ import annotations
from pathlib import Path
from typing import Literal
from uuid import uuid4
import json
import os
import shutil
import subprocess
import sys
import threading
import re
import tempfile
from fastapi import HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field
from .ocr_runtime import env_for_local_ocr

ROOT = Path(__file__).resolve().parent / 'original_document_center'
SKILL = ROOT / 'aibotdocflow'
ARCHIVE = ROOT / 'AIBOT-Document-Center-v2.1.1-WorkBuddy.zip'
DOCUMENTS = {'.pdf', '.doc', '.docx', '.xls', '.xlsx', '.ppt', '.pptx'}
TEMPLATES = {'.docx', '.xlsx', '.pptx'}
OPS = Literal['convert', 'plan', 'apply', 'batch', 'profile-diff', 'profile-upgrade', 'ocr-test']
COPY_LIMIT = 200_000_000
SLOT = threading.BoundedSemaphore(1)

class Task(BaseModel):
    operation: OPS
    project: str = Field(min_length=1, max_length=100)
    sources: list[str] = Field(default_factory=list, max_length=20)
    template: str = Field(default='', max_length=100)
    profile: str = Field(default='', max_length=110)
    format: Literal['doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'pdf'] = 'docx'
    confirmed: bool = False
    ocr: bool = True
    image_ocr: bool = False
    strict: bool = False
    limit: int = Field(default=50, ge=1, le=200)
    max_pages: int = Field(default=100, ge=1, le=100)
    paper: Literal['auto', 'a3', 'a4', 'letter'] = 'auto'
    scale: float = Field(default=1, ge=.1, le=4)

def launch(args: list[str], isolated: Path | None = None):
    env = env_for_local_ocr()
    if isolated:
        env.update(TEMP=str(isolated), TMP=str(isolated), TMPDIR=str(isolated))
    try:
        proc = subprocess.run([sys.executable, '-X', 'utf8', str(Path(__file__).with_name('document_center_entry.py')), *args],
            cwd=SKILL, env=env, capture_output=True, timeout=240, check=False,
            encoding='utf-8', errors='replace',
            creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    except subprocess.TimeoutExpired as exc:
        raise HTTPException(504, '文档中心处理超时，原件未改动。') from exc
    try:
        data = json.loads(proc.stdout)
        if not isinstance(data, dict): raise TypeError
    except (ValueError, TypeError) as exc:
        raise HTTPException(503, '原版文档中心未能启动，请检查便携包运行环境。') from exc
    return data

def register(api, data_root, project_exists, lookup_file, original_path):
    runs = data_root/'document-center'
    runs.mkdir(mode=0o700, exist_ok=True)

    def source(pid, fid, suffixes):
        record = lookup_file(fid, pid)
        if not record: raise HTTPException(404, '文件不在当前项目中。')
        ext = Path(record['name']).suffix.lower()
        if ext not in suffixes: raise HTTPException(400, '请选择受支持的文件格式。')
        src = original_path(record)
        if not src.is_file(): raise HTTPException(404, '文件已不存在。')
        return src, ext

    def get_record(pid, run):
        if not re.fullmatch(r'[a-f0-9]{32}', run):
            raise HTTPException(404, '找不到文档处理记录。')
        folder = runs/run
        try:
            record = json.loads((folder/'manifest.json').read_text(encoding='utf-8'))
            if record['project'] != pid: raise ValueError
        except (OSError, ValueError, KeyError):
            raise HTTPException(404, '找不到文档处理记录。') from None
        return folder, record

    @api.get('/document-center/doctor')
    def doctor():
        data = launch(['doctor'])
        data.get('libreoffice', {}).pop('path', None)
        data.get('ocr_engines', {}).get('tesseract', {}).pop('path', None)
        return data

    @api.get('/document-center/original')
    def package():
        return FileResponse(ARCHIVE, filename=ARCHIVE.name, media_type='application/zip')

    @api.get('/document-center/history')
    def history(project: str):
        project_exists(project)
        entries=[]
        folders=sorted((x for x in runs.iterdir() if re.fullmatch(r'[a-f0-9]{32}',x.name) and x.is_dir()), key=lambda x:x.stat().st_mtime, reverse=True)
        for folder in folders:
            try:
                _, item=get_record(project,folder.name)
            except HTTPException: continue
            entries.append({'run':folder.name, 'operation':item.get('operation',''), 'status':item.get('result',{}).get('status',''), 'count':len(item['files'])})
            if len(entries)>=40: break
        return entries

    def deliver(run, folder, record):
        files=record['files']; out=folder/'out'
        yaml_files=[f for f in files if f.endswith('.yaml')]
        mapping=(out/yaml_files[0]).read_text(encoding='utf-8')[:100_000] if len(yaml_files)==1 else ''
        return {'run':run,'files':[{'id':i,'name':f} for i,f in enumerate(files)],'result':record.get('result',{}),'mapping':mapping}

    @api.get('/document-center/{run}')
    def detail(run: str, project: str):
        project_exists(project)
        folder, record = get_record(project, run)
        return deliver(run,folder,record)

    @api.get('/document-center/{run}/file/{index}')
    def artifact(run: str, index: int, project: str):
        project_exists(project)
        folder, record = get_record(project, run)
        if not 0 <= index < len(record['files']): raise HTTPException(404)
        relative = record['files'][index]
        return FileResponse(folder/'out'/relative, filename=Path(relative).name, media_type='application/octet-stream')

    @api.post('/document-center/run')
    def run_task(task: Task):
        project_exists(task.project)
        operation = task.operation
        if operation in ('apply','batch') and not task.confirmed:
            raise HTTPException(400, '请先核对映射方案，再确认生成副本。')
        if not SLOT.acquire(blocking=False):
            raise HTTPException(409, '已有文档处理任务在运行。')
        try:
            if operation == 'ocr-test':
                with tempfile.TemporaryDirectory(prefix='aibot-doc-test-') as td:
                    return {'result':launch(['ocr-test'], Path(td)), 'files':[]}
            run = uuid4().hex
            folder = runs/run
            out = folder/'out'; out.mkdir(parents=True)
            with tempfile.TemporaryDirectory(prefix='aibot-doc-') as td:
                staged = Path(td)
                staged_bytes = 0

                def copy(fid, extensions, name):
                    nonlocal staged_bytes
                    original, ext = source(task.project, fid, extensions)
                    staged_bytes += original.stat().st_size
                    if staged_bytes > COPY_LIMIT: raise HTTPException(413, '本次任务输入总量过大。')
                    dest = staged/(name+ext)
                    shutil.copyfile(original, dest)
                    return str(dest)

                arg = [operation]
                if operation in ('convert','plan','apply','batch'):
                    if not task.sources or (operation in ('convert','batch') and len(task.sources)!=1):
                        raise HTTPException(400, '请选择正确数量的来源文件。')
                    paths = [copy(fid, {'.xlsx'} if operation=='batch' else DOCUMENTS, f'source-{i}') for i,fid in enumerate(task.sources,1)]
                    arg += (['--source', paths[0]] if operation in ('convert','batch') else ['--sources', *paths])
                if operation != 'convert':
                    template = copy(task.template, TEMPLATES, 'template')
                    arg += ['--template', template]
                if operation in ('apply','batch','profile-diff','profile-upgrade'):
                    if task.profile.startswith('run:'):
                        previous, record = get_record(task.project, task.profile[4:])
                        profiles = [rel for rel in record['files'] if rel.endswith('.yaml')]
                        if len(profiles)!=1: raise HTTPException(400, '找不到单一 YAML 映射方案。')
                        profile = staged/'mapping.yaml'
                        shutil.copyfile(previous/'out'/profiles[0], profile)
                    else:
                        profile = copy(task.profile, {'.yaml','.yml'}, 'mapping')
                    arg += ['--profile', str(profile)]
                if operation == 'convert':
                    arg += ['--to', task.format, '--out', str(out/('转换结果.'+task.format)), '--paper', task.paper, '--scale', str(task.scale)]
                elif operation in ('plan','profile-upgrade'): arg += ['--out', str(out/'字段方案.yaml')]
                elif operation == 'apply': arg += ['--out', str(out/('填写结果'+Path(template).suffix)), '--confirmed']
                elif operation == 'batch': arg += ['--outdir', str(out), '--limit', str(task.limit), '--confirmed']
                if operation in ('convert','plan','apply'):
                    if not task.ocr: arg.append('--no-ocr')
                    if task.image_ocr: arg.append('--ppt-image-ocr')
                    arg += ['--max-pages',str(task.max_pages)]
                if operation in ('convert','apply') and task.strict: arg.append('--strict')
                result = launch(arg, staged)
                # Internal paths from the original CLI must not become user links.
                def redact(value):
                    if isinstance(value, str):
                        return re.sub(r'(?i)source-(\d+)(\.[a-z]+)', r'来源文件 \1\2', value.replace(str(out)+os.sep,'').replace(str(out),'输出目录').replace(str(staged)+os.sep,''))
                    if isinstance(value, list): return [redact(x) for x in value]
                    if isinstance(value,dict): return {k:redact(v) for k,v in value.items()}
                    return value
                result=redact(result)
            files = sorted(p.name for p in out.iterdir() if p.is_file() and not p.is_symlink())
            if sum((out/f).stat().st_size for f in files) > COPY_LIMIT:
                raise HTTPException(413, '处理结果超出本地任务输出上限。')
            record={'project':task.project,'operation':operation,'files':files,'result':result}
            manifest=folder/'manifest.tmp'; manifest.write_text(json.dumps(record,ensure_ascii=False),encoding='utf-8')
            manifest.replace(folder/'manifest.json')
            return deliver(run,folder,record)
        finally:
            if 'folder' in locals() and not (folder/'manifest.json').exists(): shutil.rmtree(folder,ignore_errors=True)
            SLOT.release()

    return run_task
