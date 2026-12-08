"""Assemble a standalone Python runtime for the same OS/architecture as the package."""
from pathlib import Path
import os
import shutil
import subprocess
import sys

DESKTOP=Path(__file__).resolve().parent
ROOT=DESKTOP.parent

def main():
    import argparse
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--python",required=True,type=Path,help="Relocatable uv-managed Python interpreter")
    a=p.parse_args()
    runtime=DESKTOP/"runtime"/"office"
    if runtime.exists():
        raise SystemExit(f"{runtime} already exists; use a clean checkout or explicitly archive the existing build.")
    office=ROOT/"office-workstation"
    if not (office/"app"/"main.py").is_file():
        raise SystemExit("office-workstation source is missing")
    runtime.mkdir(parents=True)
    a.python=a.python.resolve()
    base=Path(subprocess.check_output([str(a.python),"-I","-c","import sys;print(sys.base_prefix)"],text=True).strip())
    if not base.is_dir() or os.name!="nt" and not (base/"bin"/"python3").exists():
        raise SystemExit("Supply a separate relocatable managed Python installation")
    shutil.copytree(base,runtime/"python",symlinks=True,ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
    for folder in ("app","web"):
        shutil.copytree(office/folder,runtime/folder,ignore=shutil.ignore_patterns("__pycache__", "*.pyc",".DS_Store"))
    shutil.copy2(DESKTOP/"office-launcher.py",runtime/"office-launcher.py")
    agent=runtime/"agent-runtime"
    agent.mkdir()
    shutil.copy2(DESKTOP/"runtime-launcher.py",agent)
    shutil.copy2(ROOT/"aibot-runtime"/"app.py",agent)
    interpreter=runtime/"python"/("python.exe" if os.name=="nt" else "bin/python3")
    subprocess.run(["uv","pip","install","--only-binary=:all:","--python",str(interpreter),"--target",str(runtime/"deps"),
                    "-r",str(office/"requirements.txt"),"-r",str(ROOT/"aibot-runtime"/"requirements.txt")],check=True)
    subprocess.run([str(interpreter),"-I","-B","-c",
                    "import sys; sys.path.insert(0, sys.argv[1]); import uvicorn, langgraph, pypdfium2",str(runtime/"deps")],check=True)
    # A missing bundled OCR runtime must not produce a misleading desktop download.
    code = r"""
import sys, tempfile
from pathlib import Path
sys.path[:0] = [sys.argv[1], str(Path(sys.argv[1])/'deps')]
from PIL import Image, ImageDraw, ImageFont
from app import ocr_runtime
assert ocr_runtime.available(), 'Packaged OCR models are missing'
with tempfile.TemporaryDirectory() as tmp:
    pdf = Path(tmp) / 'office-ocr.pdf'
    page = Image.new('RGB', (1230, 510), 'white')
    ImageDraw.Draw(page).text((75, 160), 'INVOICE NUMBER 8472',
                              fill='black', font=ImageFont.load_default(size=76))
    page.save(pdf, 'PDF', resolution=144)
    result = ocr_runtime.extract(pdf, [0])
    assert '8472' in result.get(0, ''), 'Bundled scanner did not retain the invoice code'
"""
    subprocess.run([str(interpreter),"-I","-B","-c",code,str(runtime)],cwd=runtime,check=True)

if __name__=="__main__":
    main()
