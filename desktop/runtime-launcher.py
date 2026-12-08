"""Packaged runtime entry point; only Electron should invoke this process."""
import os
from pathlib import Path
import re
import socket
import sys
import threading


def main():
    # Do not import application modules from CWD or from the user's package path.
    home = Path(__file__).resolve().parent
    sys.path[:0] = [str(home), str(home.parent / 'deps')]
    token = os.environ.get("AIBOT_LANGGRAPH_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{32,256}", token):
        raise SystemExit("Runtime bootstrap credentials are missing")

    def watch_parent():
        # Electron holds the write end open. EOF is also delivered on forced termination.
        try:
            sys.stdin.buffer.read(1)
        finally:
            os._exit(0)

    threading.Thread(target=watch_parent, daemon=True).start()

    # Avoid langchain tracing externalising data from an installed desktop by default.
    for key in ("LANGSMITH_TRACING", "LANGSMITH_TRACING_V2",
                "LANGCHAIN_TRACING", "LANGCHAIN_TRACING_V2"):
        os.environ[key] = "false"

    import uvicorn
    from app import app

    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as listener:
        if os.name == "nt":
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        listener.bind(("127.0.0.1", 0))
        listener.listen(64)
        server = uvicorn.Server(uvicorn.Config(
            app, host="127.0.0.1", access_log=False, workers=1, proxy_headers=False,
            ws="none", limit_concurrency=32, timeout_graceful_shutdown=2))
        print(f"AIBOT_LANGGRAPH_PORT={listener.getsockname()[1]}", flush=True)
        server.run(sockets=[listener])


if __name__ == "__main__":
    main()
