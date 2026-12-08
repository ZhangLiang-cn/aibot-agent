"""Private local attachment OCR worker. Not callable through a public shell API."""
from __future__ import annotations
from pathlib import Path
import io
import json
import math
import subprocess
import sys
sys.path.insert(0,str(Path(__file__).resolve().parent))
from ocr_runtime import attach_runtime, configure_rapidocr_offline

MAX_PIXELS=24_000_000

def detector():
    from documentflow_engine import ocr
    from functools import lru_cache

    # The vendored skill probes Tesseract languages on every recognition.
    # Cache the probes in this private worker; no upstream code/config changes.
    ocr._tesseract_exe=lru_cache(maxsize=1)(ocr._tesseract_exe)
    ocr._tesseract_languages=lru_cache(maxsize=2)(ocr._tesseract_languages)

    def detect(img):
        if img.width<1 or img.height<1 or img.width*img.height>MAX_PIXELS:
            raise ValueError('图片像素超出限制')
        try:
            text,_=ocr.recognize(img)
            return text
        except RuntimeError:
            exe=ocr._tesseract_exe()
            langs,_=ocr._tesseract_languages(exe)
            if exe and 'eng' in langs and not any(x in langs for x in ('chi_sim','chi_tra')):
                payload=io.BytesIO()
                img.convert('RGB').save(payload,format='PNG')
                run=subprocess.run([exe,'stdin','stdout','-l','eng'],input=payload.getvalue(),capture_output=True,timeout=20,
                    creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
                if not run.returncode:
                    return run.stdout.decode('utf-8','replace')
            raise ValueError('OCR 未识别到可用文本，请检查扫描质量和本机 OCR 环境') from None
    return detect


def page_text(pdf,index,detect):
    if index<0 or index>=len(pdf):return ''
    pg=pdf[index]
    try:
        w,h=pg.get_size()
        if not (math.isfinite(w) and math.isfinite(h) and w>0 and h>0):return ''
        bmp=pg.render(scale=min(2.0,math.sqrt(MAX_PIXELS/(w*h))*.99))
        try:
            with bmp.to_pil() as image:return detect(image)
        finally:bmp.close()
    finally:pg.close()


def main(path: Path, pages: list[int]) -> dict[int,str]:
    from PIL import Image
    import pypdfium2 as pdfium
    detect=detector()
    if not pages:
        with Image.open(path) as img:
            return {0:detect(img)}
    with pdfium.PdfDocument(str(path)) as pdf:
        return {index:page_text(pdf,index,detect) for index in pages[:8] if 0<=index<len(pdf)}


def serve(path,wire):
    import pypdfium2 as pdfium
    detect=detector()
    with pdfium.PdfDocument(str(path)) as pdf:
        for cmd in sys.stdin:
            pages=json.loads(cmd)
            if not isinstance(pages,list) or not 1<=len(pages)<=8 or any(type(x) is not int for x in pages):
                raise ValueError('invalid page request')
            for index in pages:
                try:
                    text=page_text(pdf,index,detect)
                except Exception:
                    # Don't discard other pages because one render failed.
                    text=''
                print(json.dumps([index,text],ensure_ascii=False),file=wire,flush=True)


if __name__=='__main__':
    try:
        attach_runtime()
        configure_rapidocr_offline()
        if len(sys.argv)==3 and sys.argv[1]=='--pdf-session':
            from contextlib import redirect_stdout
            wire=sys.stdout
            with redirect_stdout(sys.stderr):
                serve(Path(sys.argv[2]),wire)
            raise SystemExit(0)
        print(json.dumps({'pages':main(Path(sys.argv[1]),[int(x) for x in sys.argv[2:]])}, ensure_ascii=False))
    except Exception as exc:
        print(json.dumps({'error':str(exc)},ensure_ascii=False))
        raise SystemExit(1)
