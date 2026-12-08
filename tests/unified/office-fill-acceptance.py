"""Real Office extraction/fill/check/download; only the model upstream is deterministic."""
from __future__ import annotations
import argparse
import io
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import httpx
from PIL import Image, ImageDraw, ImageFont
from openpyxl import Workbook, load_workbook
from pypdf import PdfWriter
from pypdf.generic import DictionaryObject, DecodedStreamObject, NameObject


def scan(number: int) -> bytes:
    image = Image.new('RGB', (1100, 700), 'white')
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype(os.environ.get('AIBOT_QA_FONT', '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'), 50)
    draw.text((40, 275), f'PAYMENT TOTAL {number} CNY', fill='black', font=font)
    stream = io.BytesIO()
    image.save(stream, 'PDF', resolution=144)
    return stream.getvalue()


def source_with_evidence_after_80() -> bytes:
    writer = PdfWriter()
    for _ in range(81):
        writer.add_blank_page(612, 792)
        obj = DecodedStreamObject()
        obj.set_data(b'BT /F1 12 Tf 25 725 Td (FILLER PAGE WITHOUT SOURCE EVIDENCE) Tj ET')
        page = writer.pages[-1]
        page[NameObject('/Contents')] = writer._add_object(obj)
        font_ref = writer._add_object(DictionaryObject({
            NameObject('/Type'): NameObject('/Font'), NameObject('/Subtype'): NameObject('/Type1'),
            NameObject('/BaseFont'): NameObject('/Helvetica')}))
        page[NameObject('/Resources')] = DictionaryObject({NameObject('/Font'): DictionaryObject({NameObject('/F1'): font_ref})})
    writer.append(io.BytesIO(scan(5791)))
    dst = io.BytesIO()
    writer.write(dst)
    return dst.getvalue()


class FixtureModel(BaseHTTPRequestHandler):
    def do_POST(self):
        assert self.path == '/v1/chat/completions'
        req = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        worker_input = json.loads(req['messages'][1]['content'])
        cells = []
        for doc in worker_input['pdfs']:
            for pg, raw in doc['pages'].items():
                m = re.search(r'PAYMENT TOTAL\s+(5791|6832)\s+CNY', raw)
                if m:
                    row = 1 if m[1] == '5791' else 2
                    cells.append(dict(sheet='验收', cell=f'B{row}', label_cell=f'A{row}',
                                      pdf=doc['pdf'], page=int(pg), value=m[1], quote=m[0]))
        output = json.dumps(dict(cells=cells, missing=['无证金额']), ensure_ascii=False)
        packets = [dict(choices=[dict(delta=dict(content=output), finish_reason=None)]),
                   dict(choices=[dict(delta=dict(), finish_reason='stop')])]
        content = ''.join('data: '+json.dumps(x, ensure_ascii=False)+'\n\n' for x in packets)+'data: [DONE]\n\n'
        result = content.encode()
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.send_header('Content-Length', str(len(result)))
        self.end_headers()
        self.wfile.write(result)
    def log_message(self, *_): pass


def main():
    pa = argparse.ArgumentParser()
    pa.add_argument('--office', type=Path, default=Path(__file__).resolve().parents[2]/'office-workstation')
    pa.add_argument('--python', default=os.sys.executable)
    args = pa.parse_args()
    model = ThreadingHTTPServer(('127.0.0.1', 0), FixtureModel)
    threading.Thread(target=model.serve_forever, daemon=True).start()
    with tempfile.TemporaryDirectory(prefix='aibot-unified-ocr-') as state:
        token = secrets.token_urlsafe(32)
        env = {**os.environ,'AIBOT_WS_DATA':state,'AIBOT_WS_TOKEN':token,'AIBOT_WS_MODEL_NAME':'qa-fixture',
               'AIBOT_WS_MODEL_URL':f'http://127.0.0.1:{model.server_port}'}
        app = subprocess.Popen([args.python,'-m','app.launch'], cwd=args.office, env=env, stdout=subprocess.PIPE, text=True)
        try:
            port = int(app.stdout.readline().strip().split('=')[-1])
            with httpx.Client(base_url=f'http://127.0.0.1:{port}', headers={'Authorization':f'Bearer {token}'}, trust_env=False, timeout=15) as cli:
                def api(method, uri, **kw):
                    res = cli.request(method, uri, **kw)
                    assert res.is_success, (res.status_code, res.text)
                    return res
                for i in range(80):
                    try:
                        api('GET','/_alive')
                        break
                    except httpx.ConnectError:
                        if i == 79: raise
                        time.sleep(.1)
                doc = Workbook()
                ws = doc.active; ws.title='验收'
                ws['A1']='首份金额'; ws['A2']='次份金额'; ws['A3']='无证金额'; ws['C1']='=B1+B2'
                ws['B1'].number_format='0.00'
                mem=io.BytesIO(); doc.save(mem); original=mem.getvalue()
                refs=[]
                for name, data in [('late-evidence.pdf', source_with_evidence_after_80()),('scan.pdf',scan(6832)),('template.xlsx',original)]:
                    refs.append(api('POST','/api/files/stream',headers={'X-Filename':name}, content=data).json()['id'])
                task=api('POST','/api/tasks',json=dict(mode='fill-sheet',prompt='请按 PDF 原文回填所选 Excel。',refs=refs,model='env-default')).json()
                for _ in range(300):
                    item=api('GET','/api/tasks/'+task['id']).json()
                    if item['status'] in ('completed','failed','cancelled','interrupted'):break
                    time.sleep(.2)
                assert item['status']=='completed',item
                result={f['name']:api('GET',f"/api/files/{f['id']}/download").content for f in item['outputs']}
                checked = load_workbook(io.BytesIO(next(v for k,v in result.items() if k.endswith('.xlsx'))))
                sheet=checked.active
                assert (sheet['B1'].value,sheet['B2'].value,sheet['B3'].value,sheet['C1'].value,sheet['B1'].number_format)==(5791,6832,None,'=B1+B2','0.00')
                report=json.loads(next(v for k,v in result.items() if k.endswith('.json')))
                assert {(row['pdf'],row['page']) for row in report['evidence']}=={('late-evidence.pdf',82),('scan.pdf',1)},report
                assert api('GET',f'/api/files/{refs[-1]}/download').content==original
                print('PASS real PDF/OCR and Excel delivery: two original field values on pages 82 and 1, source labels, missing field blank, formula/style/original unchanged. Model endpoint is a deterministic fixture.')
        finally:
            app.terminate()
            app.wait(timeout=15)
            model.shutdown()

if __name__=='__main__':
    main()
