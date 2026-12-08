"""Desktop-only bootstrap for the packaged office sidecar."""
import os
from pathlib import Path
import re
import socket
import sys
import threading

def main():
    if len(sys.argv) != 2 or not re.fullmatch(r"[0-9a-f]{64}", os.environ.get("AIBOT_WS_TOKEN", "")):
        raise SystemExit("Office bootstrap configuration is missing")
    root = Path(sys.argv[1]).resolve()
    sys.path[:0] = [str(root), str(root / "deps")]
    import uvicorn
    from app.main import app
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
        if os.name == "nt":
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        listener.bind(("127.0.0.1", 0))
        listener.listen(128)
        server = uvicorn.Server(uvicorn.Config(
            app, host="127.0.0.1", proxy_headers=False, access_log=False, workers=1,
            ws="none", log_level="warning", timeout_graceful_shutdown=2))
        def watch_parent():
            try:
                sys.stdin.buffer.read(1)
            finally:
                server.should_exit = True
        threading.Thread(target=watch_parent, daemon=True).start()
        print(f"WORKSTATION_PORT={listener.getsockname()[1]}", flush=True)
        server.run(sockets=[listener])

if __name__ == "__main__":
    main()
