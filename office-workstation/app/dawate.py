"""Optional locally configured OpenAI-compatible enterprise model."""
import json
import os
from urllib.parse import urlsplit

ID = 'dawate-intranet'
MODEL = os.getenv('AIBOT_OFFICE_ENTERPRISE_MODEL', '').strip()
BASE = os.getenv('AIBOT_OFFICE_ENTERPRISE_BASE', '').strip().rstrip('/')
NAME = '内网模型'
if BASE and BASE.endswith('/v1'):
    BASE = BASE[:-3]
try:
    parsed = urlsplit(BASE)
    ENABLED = bool(MODEL and parsed.scheme == 'https' and parsed.hostname and not any((
        parsed.username,parsed.password,parsed.query,parsed.fragment)))
except ValueError:
    ENABLED = False

def profile():
    return dict(id=ID,name=NAME,kind='cloud',url=BASE,model=MODEL) if ENABLED else None

def probe(client,headers):
    with client.stream('POST',BASE+'/v1/chat/completions',headers=headers,json={
        'model':MODEL,'messages':[{'role':'user','content':'请只回复 OK'}],'stream':True,'max_tokens':128,
    }) as response:
        response.raise_for_status()
        done=False
        for line in response.iter_lines():
            if not line.startswith('data:'):continue
            data=line[5:].strip()
            if data=='[DONE]':return done
            for result in json.loads(data).get('choices',[]):
                done |= bool((result.get('delta') or {}).get('content','').strip())
                if result.get('finish_reason')=='length':return False
                if result.get('finish_reason')=='stop':return done
    return False
