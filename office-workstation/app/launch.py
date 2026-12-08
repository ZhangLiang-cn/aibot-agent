import os, socket, sys, threading, webbrowser
import uvicorn
from .main import TOKEN
def main():
    with socket.socket() as s:
        s.bind(('127.0.0.1',0));port=s.getsockname()[1]
        print('WORKSTATION_PORT='+str(port),flush=True)
        if '--browser' in sys.argv:
            threading.Timer(1,lambda:webbrowser.open(f'http://127.0.0.1:{port}/#token={TOKEN}')).start()
        s.listen(128)
        uvicorn.Server(uvicorn.Config('app.main:app',host='127.0.0.1',port=port,access_log=False,log_level='warning')).run(sockets=[s])
if __name__=='__main__':main()
