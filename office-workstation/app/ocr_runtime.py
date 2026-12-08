"""Local OCR runtime discovery and isolated attachment extraction."""
from __future__ import annotations
import os
from pathlib import Path
import shutil
import subprocess
import sys
import json
from threading import BoundedSemaphore

BASE = Path(__file__).resolve().parents[1]
DESKTOP_DEPS = BASE / 'deps'
PACKAGED = BASE / ('document-center-ocr' if os.name == 'nt' else 'deps')
DEVELOPMENT = BASE / 'build' / 'document-center-ocr-linux'
TESSERACT = BASE / 'tesseract-runtime'
ORIGINAL_SCRIPTS = Path(__file__).resolve().parent / 'original_document_center' / 'aibotdocflow' / 'scripts'
OCR_SLOTS = BoundedSemaphore(1)


def prepare_native_paths(env: dict[str, str]) -> None:
    """Expose portable Tesseract to unchanged original CLI (not global PATH)."""
    if os.name == 'nt' and (TESSERACT / 'tesseract.exe').is_file():
        env['PATH'] = str(TESSERACT) + os.pathsep + env.get('PATH', '')
        env['TESSDATA_PREFIX'] = str(TESSERACT / 'tessdata')


def env_for_local_ocr() -> dict[str, str]:
    allowed = ('PATH','SYSTEMROOT','WINDIR','SYSTEMDRIVE','COMSPEC','PROGRAMFILES','ProgramFiles(x86)','TMP','TEMP','HOME','USERPROFILE',
               'APPDATA','LOCALAPPDATA','LANG','LC_ALL','TESSDATA_PREFIX','LD_LIBRARY_PATH','FONTCONFIG_PATH','FONTCONFIG_FILE','PYTHONPATH')
    env = {k: os.environ[k] for k in allowed if k in os.environ}
    if os.name != 'nt' and (TESSERACT/'bin'/'tesseract').is_file():
        env['PATH']=str(TESSERACT/'bin')+os.pathsep+env.get('PATH','')
        env['TESSDATA_PREFIX']=str(TESSERACT/'tessdata')
    env.update(PYTHONUTF8='1', PYTHONIOENCODING='utf-8', PYTHONDONTWRITEBYTECODE='1', OMP_THREAD_LIMIT='2')
    prepare_native_paths(env)
    return env


def attach_runtime() -> None:
    """Only the private child process adds the separate OCR wheel directory."""
    if (DESKTOP_DEPS / 'rapidocr' / 'models').is_dir():
        sys.path.insert(0, str(DESKTOP_DEPS))
    elif os.name == 'nt' and (PACKAGED / '.aibot-ready').is_file():
        sys.path.insert(0, str(PACKAGED))
    elif os.name != 'nt' and (PACKAGED / 'rapidocr' / 'models').is_dir():
        sys.path.insert(0, str(PACKAGED))
    elif os.name != 'nt' and (DEVELOPMENT / '.aibot-ready').is_file():
        sys.path.insert(0, str(DEVELOPMENT))
    sys.path.insert(0, str(ORIGINAL_SCRIPTS))
    prepare_native_paths(os.environ)


def configure_rapidocr_offline() -> None:
    try:
        from rapidocr.utils.download_file import DownloadFile
        from rapidocr import RapidOCR
    except (ImportError, OSError):
        return

    def reject_download(*_args, **_kwargs):
        raise RuntimeError('内置 OCR 模型缺失或校验失败，文档运行时不会联网下载。')

    DownloadFile._make_http_request = staticmethod(reject_download)

    # Bound concurrent inference threads. Only modify the in-process session
    # options, not the published model/config/engine files.
    original_initialize = RapidOCR._initialize
    def bounded_initialize(self, cfg):
        cfg.EngineConfig.onnxruntime.intra_op_num_threads = max(1,min(2,os.cpu_count() or 1))
        cfg.EngineConfig.onnxruntime.inter_op_num_threads = 1
        return original_initialize(self, cfg)
    RapidOCR._initialize = bounded_initialize


def available() -> bool:
    marker = PACKAGED if os.name == 'nt' else DEVELOPMENT
    if (marker / '.aibot-ready').is_file() or (DESKTOP_DEPS/'rapidocr'/'models').is_dir():
        return True
    return (os.name == 'nt' and (TESSERACT/'tesseract.exe').is_file()) or bool(shutil.which('tesseract'))


def extract(path: Path, pages: list[int] | None = None) -> dict[int, str]:
    """Run native OCR in a memory-isolated child, using only local models."""
    pages = pages or []
    with OCR_SLOTS:
        try:
            proc = subprocess.run([sys.executable, '-X', 'utf8', str(Path(__file__).with_name('ocr_worker.py')), str(path.resolve()),
                *[str(i) for i in pages]], cwd=BASE, env=env_for_local_ocr(), encoding='utf-8', errors='replace', capture_output=True,
                timeout=30+15*len(pages), check=False, creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
        except subprocess.TimeoutExpired as exc:
            raise ValueError('本机 OCR 运行超时；请拆分或缩小扫描文件后重试') from exc
        try:
            result=json.loads(proc.stdout)
            if result.get('error'):
                raise ValueError(str(result['error'])[:160])
            if proc.returncode or not isinstance(result.get('pages'),dict):
                raise TypeError
            return {int(k):str(v) for k,v in result['pages'].items()}
        except (json.JSONDecodeError, KeyError, TypeError) as exc:
            raise ValueError('本机 OCR 运行失败；请检查处理文件和 OCR 环境') from exc


class PDFSession:
    """One isolated local OCR process per active file; one model initialization."""
    def __init__(self,path):
        self.path=path
        self.proc=None
        self.recycles=0
        self.start_failures=0

    def __enter__(self):
        return self

    def __exit__(self,*_):
        self.close()

    def close(self):
        proc,self.proc=self.proc,None
        if proc is None:return
        try:
            if proc.poll() is None:
                try:proc.kill()
                except ProcessLookupError:pass
            proc.wait(timeout=5)
        finally:
            try:
                for pipe in (proc.stdin,proc.stdout):
                    if pipe:
                        try:pipe.close()
                        except OSError:pass
            finally:
                PDF_SLOTS.release()

    def start(self,optional=False):
        from queue import Queue
        from threading import Thread
        if not PDF_SLOTS.acquire(optional):return False
        try:
            self.proc=subprocess.Popen([sys.executable,'-u','-X','utf8',str(Path(__file__).with_name('ocr_worker.py')),
                '--pdf-session',str(self.path.resolve())],cwd=BASE,env=env_for_local_ocr(),encoding='utf-8',errors='replace',
                stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
        except BaseException:
            PDF_SLOTS.release()
            raise
        self.messages=Queue()
        stream=self.proc.stdout
        queue=self.messages
        def read():
            try:
                for line in stream:queue.put(line)
            finally:queue.put(None)
        Thread(target=read,name='ocr-result',daemon=True).start()
        self.recycles=0
        return True

    def read(self,pages,retry_tail=True,optional=False):
        from queue import Empty
        if not pages:return {}
        if not self.proc or self.recycles>=512:
            self.close()
            if not self.start(optional):return None
        result={}
        try:
            self.proc.stdin.write(json.dumps(pages)+'\n')
            self.proc.stdin.flush()
            for page in pages:
                line=self.messages.get(timeout=45)
                if line is None:raise ValueError('OCR worker closed')
                p,text=json.loads(line)
                if p!=page or not isinstance(text,str):raise ValueError('invalid OCR response')
                result[page]=text
                self.recycles+=1
                self.start_failures=0
        except (Empty,OSError,ValueError,TypeError):
            # Keep results already received; let the remaining pages get a
            # clean process. Skip the offender itself to prevent retry storms.
            self.close()
            if not result:
                self.start_failures+=1
                if self.start_failures>=2:
                    raise ValueError('本机 OCR 引擎连续无响应；已中止，未将未处理的页计为成功。') from None
            waiting=[i for i in pages if i not in result]
            if retry_tail and len(waiting)>1:
                result.update(self.read(waiting[1:],retry_tail=False,optional=True) or {})
        return result



class _WorkerBudget:
    """A spare worker yields to any waiting file at the next batch boundary."""
    def __init__(self):
        from threading import Condition
        self.condition=Condition()
        self.free=2
        self.waiting=0

    def acquire(self,optional):
        with self.condition:
            if optional:
                if self.free<1 or self.waiting:return False
                self.free-=1
                return True
            self.waiting+=1
            try:
                self.condition.wait_for(lambda: self.free>0)
                self.free-=1
                return True
            finally:
                self.waiting-=1

    def release(self):
        with self.condition:
            self.free+=1
            self.condition.notify_all()

    def peer_waiting(self):
        with self.condition:return bool(self.waiting)


PDF_SLOTS=_WorkerBudget()


def _allow_speed_lane():
    try:count=len(os.sched_getaffinity(0))
    except (AttributeError,OSError):count=os.cpu_count() or 1
    return count>=4


class ParallelPDF:
    def __init__(self,path):
        self.main=PDFSession(path)
        self.spare=PDFSession(path)
        self.executor=None

    def __enter__(self):return self

    def __exit__(self,*_):
        try:
            if self.executor:self.executor.shutdown()
        finally:
            try:self.spare.close()
            finally:self.main.close()

    def read(self,pages):
        # Start the primary first; two jobs cannot each hold a spare and then
        # block waiting for a primary. Keep workers warm across batches.
        if self.main.recycles>=512:
            self.spare.close()
            self.main.close()
        if self.main.proc is None:self.main.start()
        if PDF_SLOTS.peer_waiting():self.spare.close()
        parallel=False
        if len(pages)>=4 and _allow_speed_lane():
            parallel=self.spare.proc is not None or self.spare.start(optional=True)
        if not parallel:return self.main.read(pages)
        if self.executor is None:
            from concurrent.futures import ThreadPoolExecutor
            self.executor=ThreadPoolExecutor(max_workers=1,thread_name_prefix='ocr-spare')
        middle=len(pages)//2
        future=self.executor.submit(self.spare.read,pages[middle:],optional=True)
        try:head=self.main.read(pages[:middle])
        finally:
            tail=future.result()
            if PDF_SLOTS.peer_waiting():self.spare.close()
        if tail is None:tail=self.main.read(pages[middle:])
        return {**head,**tail}
