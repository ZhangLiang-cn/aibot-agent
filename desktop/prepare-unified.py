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

if __name__=="__main__":
    main()
