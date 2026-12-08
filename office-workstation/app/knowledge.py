"""Searchable project archive for completed tasks, separate from model context.

Only short excerpts and output metadata are indexed, never source documents,
provider credentials or tool payloads. There is deliberately no model call
or automatic retrieval from this archive into a prompt.
"""
from __future__ import annotations

import json
import re
import unicodedata

SCHEMA = """
CREATE TABLE IF NOT EXISTS knowledge_settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    enabled INTEGER NOT NULL CHECK (enabled IN (0, 1))
);
INSERT OR IGNORE INTO knowledge_settings (id, enabled) VALUES (1, 1);
CREATE TABLE IF NOT EXISTS knowledge_entries (
    id TEXT PRIMARY KEY,
    project TEXT NOT NULL,
    thread TEXT NOT NULL,
    thread_title TEXT NOT NULL,
    task TEXT NOT NULL UNIQUE,
    mode TEXT NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('chat', 'work')),
    title TEXT NOT NULL,
    summary TEXT NOT NULL,
    outputs TEXT NOT NULL,
    created TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS knowledge_by_project ON knowledge_entries(project, created DESC);
CREATE INDEX IF NOT EXISTS knowledge_by_kind ON knowledge_entries(project, kind, created DESC);
CREATE VIRTUAL TABLE IF NOT EXISTS knowledge_search USING fts5(
    title, summary, thread_title, output_names, tokenize='trigram'
);
CREATE TRIGGER IF NOT EXISTS knowledge_delete_search AFTER DELETE ON knowledge_entries
BEGIN
    DELETE FROM knowledge_search WHERE rowid = old.rowid;
END;
"""
_OMITTED = '检测到可能含敏感信息，未保存内容摘要。可返回原会话查看。'
# Check the original and a compatibility-normalized form before any truncation.
# These are heuristics, not a blanket guarantee for unlabelled human secrets.
_SENSITIVE = re.compile(
    r"""(?ix)
       -----BEGIN\s+(?:[A-Z0-9 ]+\s+)?PRIVATE\s+KEY-----
     | \b(?:bearer|basic)\s+[A-Z0-9/+=._~\-]{8,}
     | \b(?:api[\s_.\-]*key|password|passwd|access[\s_.\-]*token|refresh[\s_.\-]*token|
              client[\s_.\-]*secret|private[\s_.\-]*key|secret|token|authorization|cookie)
             \s*['"]?\s*(?:[:=]|\bis\b)\s*\S
     | (?:密码|密钥|令牌|验证码|口令|访问凭据|客户端密文)\s*['"]?\s*(?:[:=：]|是|为|如下)\s*\S
     | \b(?:sk[-_][A-Z0-9_-]{12,}|(?:gh[pousr]_|github_pat_|glpat-|xox[baprs]-|AIza)[A-Z0-9_\-]{10,}|
              (?:AKIA|ASIA)[A-Z0-9]{16}|eyJ[A-Z0-9_-]{8,}\.[A-Z0-9_-]{8,}\.[A-Z0-9_-]{6,})
     | \b(?:https?|sftp|ftp)://[^\s/]+:[^\s/]+@
     | \b(?:postgres(?:ql)?|mysql|mongodb(?:\+srv)?|redis)://\S+
     | [\?&](?:sig(?:nature)?|x-amz-signature|x-amz-credential|x-goog-signature|key|auth|code|token)=\S+
    """
)
_CONTROLS = re.compile(r'[\x00-\x08\x0b-\x1f\x7f\u202a-\u202e\u2066-\u2069\u200b-\u200f\uFEFF]')
_URL = re.compile(r"""(?i)\b(?:https?|sftp|ftp)://[^\s<>"“”'，。；、]+""")

_MODE_NAMES = {
    'chat': '对话', 'desktop': '电脑操作', 'convert': '文档转换', 'archive': '附件打包',
    'inventory': '文件盘点', 'pdfmerge': '合并 PDF', 'webread': '网页阅读',
    'contracts': '合同汇总', 'data': '表格分析', 'word': '制作 Word', 'slides': '制作演示文稿',
    'digest': '资料摘录',
}


def sensitive(*values: str) -> bool:
    for value in values:
        if not value:
            continue
        if len(value) > 128_000:
            return True
        if _SENSITIVE.search(value) or _SENSITIVE.search(_CONTROLS.sub('', unicodedata.normalize('NFKC', value))):
            return True
    return False


def _short(value: str, max_chars: int) -> str:
    """Keep a short local excerpt, strip all URL query strings/fragments."""
    plain = _CONTROLS.sub('', value or '')
    plain = _URL.sub(lambda m: re.split(r'[?#]', m[0], maxsplit=1)[0], plain)
    return ' '.join(plain.split())[:max_chars]


def enabled(db) -> bool:
    return bool(db.execute('SELECT enabled FROM knowledge_settings WHERE id=1').fetchone()[0])


def set_enabled(db, value: bool) -> bool:
    db.execute('UPDATE knowledge_settings SET enabled=? WHERE id=1', (int(value),))
    return enabled(db)


def record(db, job: dict, result: str, finished: str) -> bool:
    """Called inside the same transaction as output and task commit."""
    if not enabled(db):
        return False
    thread = db.execute('SELECT title FROM threads WHERE id=? AND project=?', (job['thread'], job['project'])).fetchone()
    if not thread:
        return False
    mode = job['mode']
    label = _MODE_NAMES.get(mode, '已完成任务')
    names = db.execute(
        "SELECT id,name,size FROM files WHERE task=? AND project=? AND kind='output' ORDER BY rowid",
        (job['id'], job['project']),
    ).fetchall()
    confidential = sensitive(job['prompt'], result, thread[0]) or any(sensitive(o[1]) for o in names)
    outputs = [{'id': row[0], 'name': '成果文件' if confidential else (_short(row[1], 170) or '成果文件'), 'size': row[2]} for row in names]
    title = (label if confidential else _short(job['prompt'], 90)) or label
    summary = _OMITTED if confidential else (_short(result, 420) or '已完成，返回原会话查看。')
    original_title = label if confidential else (_short(thread[0], 100) or label)
    cur = db.execute(
        'INSERT INTO knowledge_entries(id,project,thread,thread_title,task,mode,kind,title,summary,outputs,created) '
        'VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(task) DO NOTHING',
        (
            job['id'], job['project'], job['thread'], original_title, job['id'], mode,
            'chat' if mode == 'chat' else 'work', title, summary,
            json.dumps(outputs, ensure_ascii=False), finished,
        ),
    )
    if cur.rowcount != 1:
        return False
    db.execute(
        'INSERT INTO knowledge_search(rowid,title,summary,thread_title,output_names) VALUES(?,?,?,?,?)',
        (cur.lastrowid, title, summary, original_title, ' '.join(item['name'] for item in outputs)),
    )
    return True


def list_items(db, project: str, q: str, kind: str, limit: int) -> list[dict]:
    query = ' '.join(q.split())
    constraints = ['e.project=?']
    params: list = [project]
    join = ''
    order = 'e.created DESC, e.rowid DESC'
    if kind != 'all':
        constraints.append('e.kind=?')
        params.append(kind)
    if query:
        if len(query) >= 3:
            join = ' JOIN knowledge_search ON knowledge_search.rowid=e.rowid'
            constraints.append('knowledge_search MATCH ?')
            # Search a literal phrase; the user cannot insert FTS operators.
            params.append('"' + query.replace('"', '""') + '"')
            order = 'bm25(knowledge_search), e.created DESC, e.rowid DESC'
        else:
            constraints.append(
                "(instr(lower(e.title),lower(?))>0 OR instr(lower(e.summary),lower(?))>0 OR "
                "instr(lower(e.thread_title),lower(?))>0 OR EXISTS (SELECT 1 FROM json_each(e.outputs) "
                "WHERE instr(lower(json_extract(value,'$.name')),lower(?))>0))"
            )
            params.extend([query] * 4)
    rows = db.execute(
        f"SELECT e.* FROM knowledge_entries e{join} WHERE {' AND '.join(constraints)} ORDER BY {order} LIMIT ?",
        [*params, limit],
    )
    items = []
    for row in rows:
        item = dict(row)
        item['outputs'] = json.loads(item['outputs'])
        items.append(item)
    return items


def delete(db, entry: str) -> bool:
    return bool(db.execute('DELETE FROM knowledge_entries WHERE id=?', (entry,)).rowcount)


def clear(db, project: str) -> int:
    return db.execute('DELETE FROM knowledge_entries WHERE project=?', (project,)).rowcount
