"""Page-complete local indexing; budgeted processing of selected evidence."""
from __future__ import annotations
import json
import re
from . import ocr_runtime

PAGE_BATCH = 8
MAX_PART = 6000
LOCATION = re.compile(r'^第 (\d+) 页(?: · (\d+))?$')


def extract(path, progress, start_after=0, unread=()):
    from pypdf import PdfReader
    with path.open('rb') as source, ocr_runtime.ParallelPDF(path) as worker:
        doc = PdfReader(source)
        if doc.is_encrypted:
            raise ValueError('PDF 已加密，请解密后重新导入。')
        total = len(doc.pages)
        if not total:
            raise ValueError('PDF 没有页面。')
        if not 0<=start_after<=total:raise ValueError('PDF 页数与原索引不一致，请重新导入。')
        failed = list(unread)
        progress(start_after,total,failed)
        for start in range(start_after, total, PAGE_BATCH):
            texts = {}
            scans = []
            for i in range(start, min(start + PAGE_BATCH, total)):
                try:
                    raw = (doc.pages[i].extract_text() or '').strip()
                except (ValueError, RuntimeError, TypeError, KeyError):
                    raw = ''
                if len(re.sub(r'\s','', raw)) < 12:
                    scans.append(i)
                texts[i] = raw
            if scans and ocr_runtime.available():
                read=worker.read(scans)
                for i in scans:
                    texts[i] = read.get(i,'').strip() or texts[i]
            for i, raw in texts.items():
                if not raw or (i in scans and not re.sub(r'\s','',raw)):
                    failed.append(i+1)
                    continue
                for off in range(0, len(raw), MAX_PART):
                    loc = f'第 {i+1} 页' + (f' · {off//MAX_PART+1}' if off else '')
                    yield loc,raw[off:off+MAX_PART]
            progress(min(start+PAGE_BATCH,total),total,failed)


def dumps(x):
    return json.dumps(x,ensure_ascii=False,separators=(',',':'))


def weight(x):
    return (len(x.encode('utf-8'))+2)//3+18


def batches(items, cap, make):
    """No discarded pages. Split only in the task, retaining file and page IDs."""
    group = []
    used = 0
    for item in items:
        parts = [item]
        while parts:
            part = parts.pop()
            n = weight(dumps(part))
            if n > cap:
                text = part[-1]
                mid = len(text)//2
                if not mid:
                    raise ValueError('当前模型上下文设置太小，无法容纳附件的来源和任务说明。')
                parts.extend([part[:-1]+[text[mid:]],part[:-1]+[text[:mid]]])
                continue
            if group and used+n>cap:
                yield make(group)
                group,used=[],0
            group.append(part)
            used+=n
    if group:
        yield make(group)
