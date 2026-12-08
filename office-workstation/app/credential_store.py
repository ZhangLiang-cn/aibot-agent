"""OS-encrypted model credentials brokered by this app's local desktop process."""
from __future__ import annotations

from http.client import HTTPConnection, HTTPException
import json
import os
from threading import RLock

# Don't inherit the broker secret in office or OCR subprocesses.
_PORT = os.environ.pop('AIBOT_WS_VAULT_PORT', '')
_TOKEN = os.environ.pop('AIBOT_WS_VAULT_TOKEN', '')
_LOCK = RLock()
_SESSION: dict[str, tuple[str, str]] = {}


def _request(op: str, **values) -> dict:
    if not _PORT or not _TOKEN:
        return {}
    conn = None
    try:
        conn = HTTPConnection('127.0.0.1', int(_PORT), timeout=2.5)
        conn.request('POST', '/private/model-key', json.dumps({'op': op, **values}),
                     headers={'Authorization': f'Bearer {_TOKEN}',
                              'Content-Type': 'application/json', 'Connection': 'close'})
        response = conn.getresponse()
        if response.status != 200:
            return {}
        data = json.loads(response.read(4096))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError, HTTPException):
        return {}
    finally:
        if conn is not None:
            conn.close()


def read(model_id: str, target: str) -> str:
    with _LOCK:
        entry = _SESSION.get(model_id)
        if entry is not None:
            return entry[1] if entry[0] == target else ''
        key = _request('read', id=model_id, target=target).get('key', '')
        if isinstance(key, str) and key:
            _SESSION[model_id] = (target, key)
            return key
        return ''


def put(model_id: str, target: str, key: str) -> bool:
    if not key or len(key) > 1200 or any(not 33 <= ord(c) <= 126 for c in key):
        raise ValueError('API Key 格式不正确')
    with _LOCK:
        persisted = _request('save', id=model_id, target=target, key=key).get('ok') is True
        # A replaced key must not silently resurrect an obsolete stored version.
        if not persisted:
            _request('clear', id=model_id)
        _SESSION[model_id] = (target, key)
        return persisted


def remove(model_id: str) -> bool:
    with _LOCK:
        _SESSION[model_id] = ('', '')
        return _request('clear', id=model_id).get('ok') is True


def status() -> str:
    return 'protected' if _request('status').get('status') == 'protected' else 'session'
