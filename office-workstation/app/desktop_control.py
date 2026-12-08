"""User-approved, window-bound Win32 automation. No shell, model or network access."""
from __future__ import annotations
import ctypes as C, ctypes.wintypes as W, os, io, secrets, sys, threading, time
from dataclasses import dataclass
from pathlib import Path
from pydantic import BaseModel, Field, model_validator
from typing import Literal
class DesktopError(ValueError):pass

class Action(BaseModel):
    type: Literal['focus','click','type','key','press','wait','verify']
    x:float|None=Field(default=None,ge=0,le=1,allow_inf_nan=False)
    y:float|None=Field(default=None,ge=0,le=1,allow_inf_nan=False)
    text:str|None=Field(default=None,max_length=1400)
    key:Literal['Tab','Left','Right','Up','Down','Home','End','PageUp','PageDown']|None=None
    seconds:float|None=Field(default=None,ge=.15,le=2,allow_inf_nan=False)
    @model_validator(mode='after')
    def verify_args(self):
        kinds={'focus':set(),'click':{'x','y'},'type':{'text'},'key':{'key'},'press':{'key'},'wait':{'seconds'},'verify':{'text'}}
        if {k for k in ('x','y','text','key','seconds') if getattr(self,k) is not None}!=kinds[self.type]:raise ValueError('桌面步骤参数不完整或包含多余参数')
        if self.type in ('type','verify'):
            if not self.text.strip() or any(ord(x)<32 and x not in '\r\n' for x in self.text):raise ValueError('仅允许非空纯文本，不接受控制字符')
        return self

class Draft(BaseModel):
    project:str=Field(min_length=1,max_length=100)
    thread:str=Field(default='',max_length=100)
    target:str=Field(min_length=1,max_length=100,pattern=r'^(new-note|[0-9]+:[0-9]+)$')
    actions:list[Action]=Field(min_length=1,max_length=8)
    @model_validator(mode='after')
    def valid(self):
        if any(a.type=='focus' for a in self.actions[1:]):raise ValueError('每项计划只能操作同一个窗口')
        if sum(len(a.text or '') for a in self.actions)>1800:raise ValueError('计划文本总长度最多 1800 个字符')
        return self

@dataclass
class Target:
    hwnd:int
    pid:int
    exe:str
    title:str
    started:int=0
    @property
    def identifier(self):return f'{self.hwnd}:{self.pid}'
    def label(self):return self.title+' · '+self.exe
@dataclass
class Approved:
    window:Target|None
    draft:Draft
    until:float
    generation:int

ALLOW={'notepad.exe','calc.exe','calculatorapp.exe','winword.exe','excel.exe','powerpnt.exe','wps.exe','et.exe','wpp.exe','soffice.bin'}
NOTE={'notepad.exe'}
KEYS={'Tab':9,'Left':37,'Right':39,'Up':38,'Down':40,'Home':36,'End':35,'PageUp':33,'PageDown':34}
UPTR=C.c_size_t
class Mouse(C.Structure):
    _fields_=[('dx',W.LONG),('dy',W.LONG),('data',W.DWORD),('flags',W.DWORD),('time',W.DWORD),('extra',UPTR)]
class Keyboard(C.Structure):
    _fields_=[('vk',W.WORD),('scan',W.WORD),('flags',W.DWORD),('time',W.DWORD),('extra',UPTR)]
class Hardware(C.Structure):
    _fields_=[('msg',W.DWORD),('l',W.WORD),('h',W.WORD)]
class Fields(C.Union):
    _fields_=[('mouse',Mouse),('key',Keyboard),('hw',Hardware)]
class Input(C.Structure):
    _fields_=[('type',W.DWORD),('u',Fields)]
class Gui(C.Structure):
    _fields_=[('size',W.DWORD),('flags',W.DWORD),('active',W.HWND),('focus',W.HWND),('capture',W.HWND),('menu',W.HWND),('move',W.HWND),('caret',W.HWND),('rect',W.RECT)]
def normalized(input:str):return input.replace('\r\n','\n').replace('\r','\n')

class WinDriver:
    def __init__(self):
        if sys.platform!='win32':raise DesktopError('本版桌面操作只支持 Windows 窗体')
        self.u=C.WinDLL('user32',use_last_error=True);self.k=C.WinDLL('kernel32',use_last_error=True)
        ptr=W.HWND;bool_=W.BOOL;rect=C.POINTER(W.RECT);pt=C.POINTER(W.POINT);ulong=W.DWORD
        self.enum_cb=C.WINFUNCTYPE(bool_,ptr,W.LPARAM)
        self._spec(self.u,'EnumWindows',bool_,[self.enum_cb,W.LPARAM])
        for name,rest,args in [
            ('GetForegroundWindow',ptr,[]),('GetAncestor',ptr,[ptr,W.UINT]),('GetWindowThreadProcessId',ulong,[ptr,C.POINTER(ulong)]),
            ('GetWindowTextLengthW',C.c_int,[ptr]),('GetWindowTextW',C.c_int,[ptr,W.LPWSTR,C.c_int]),
            ('IsWindow',bool_,[ptr]),('IsWindowVisible',bool_,[ptr]),('IsIconic',bool_,[ptr]),
            ('ShowWindowAsync',bool_,[ptr,C.c_int]),('SetForegroundWindow',bool_,[ptr]),('BringWindowToTop',bool_,[ptr]),('AttachThreadInput',bool_,[ulong,ulong,bool_]),
            ('GetGUIThreadInfo',bool_,[ulong,C.POINTER(Gui)]),('GetClassNameW',C.c_int,[ptr,W.LPWSTR,C.c_int]),('GetWindowLongW',W.LONG,[ptr,C.c_int]),
            ('GetWindowRect',bool_,[ptr,rect]),('GetClientRect',bool_,[ptr,rect]),('ClientToScreen',bool_,[ptr,pt]),
            ('WindowFromPoint',ptr,[W.POINT]),('SetCursorPos',bool_,[C.c_int,C.c_int]),('GetAsyncKeyState',C.c_short,[C.c_int]),
            ('SendInput',W.UINT,[W.UINT,C.POINTER(Input),C.c_int]),
            ('SendMessageTimeoutW',W.LPARAM,[ptr,W.UINT,W.WPARAM,W.LPARAM,W.UINT,W.UINT,C.POINTER(UPTR)]),
        ]:self._spec(self.u,name,rest,args)
        for name,rest,args in [
            ('OpenProcess',W.HANDLE,[ulong,bool_,ulong]),('CloseHandle',bool_,[W.HANDLE]),
            ('QueryFullProcessImageNameW',bool_,[W.HANDLE,ulong,W.LPWSTR,C.POINTER(ulong)]),
            ('GetProcessTimes',bool_,[W.HANDLE]+[C.POINTER(W.FILETIME)]*4),('GetCurrentThreadId',ulong,[])
        ]:self._spec(self.k,name,rest,args)
        try:
            self.u.SetProcessDpiAwarenessContext.argtypes=[C.c_void_p]
            self.u.SetProcessDpiAwarenessContext(C.c_void_p(-4))
        except Exception:pass
    @staticmethod
    def _spec(dll,name,result,args):
        f=getattr(dll,name);f.restype=result;f.argtypes=args
    def thread(self,hwnd):
        pid=W.DWORD();t=self.u.GetWindowThreadProcessId(hwnd,C.byref(pid));return t,pid.value
    def process(self,pid):
        h=self.k.OpenProcess(0x1000,False,pid)
        if not h:return ('',0)
        try:
            buffer=C.create_unicode_buffer(32768);n=W.DWORD(len(buffer));ft=[W.FILETIME() for _ in range(4)]
            if not self.k.QueryFullProcessImageNameW(h,0,buffer,C.byref(n)):return ('',0)
            if not self.k.GetProcessTimes(h,*[C.byref(x) for x in ft]):return ('',0)
            return (buffer.value.casefold(),(ft[0].dwHighDateTime<<32)|ft[0].dwLowDateTime)
        finally:self.k.CloseHandle(h)
    def trusted(self,filename):
        b=os.path.basename(filename)
        if b not in ALLOW:return False
        roots=[os.environ.get(x,'') for x in ('SystemRoot','ProgramFiles','ProgramFiles(x86)','ProgramW6432')]
        try:return any(os.path.commonpath([filename,os.path.normpath(root).casefold()])==os.path.normpath(root).casefold() for root in roots if root and os.path.splitdrive(root)[0].casefold()==os.path.splitdrive(filename)[0].casefold())
        except ValueError:return False
    def identity(self,hwnd):
        if not hwnd or not self.u.IsWindow(hwnd) or not self.u.IsWindowVisible(hwnd):raise DesktopError('目标窗口已经关闭或隐藏')
        _,pid=self.thread(hwnd);path,started=self.process(pid)
        if not started or not self.trusted(path):raise DesktopError('目标不在受支持的本地办公应用范围')
        tl=self.u.GetWindowTextLengthW(hwnd)
        if not tl or tl>4096:raise DesktopError('无法确认目标窗口标题')
        b=C.create_unicode_buffer(tl+1); self.u.GetWindowTextW(hwnd,b,len(b))
        if not b.value:raise DesktopError('无法确认目标窗口标题')
        return Target(int(hwnd),pid,os.path.basename(path),b.value[:180],started)
    def windows(self):
        acc=[]
        def one(h,_):
            try:
                if len(acc)<40:acc.append(self.identity(h))
            except DesktopError:pass
            return True
        self.u.EnumWindows(self.enum_cb(one),0);return acc
    def same(self,t):
        x=self.identity(t.hwnd)
        if (x.pid,x.started,x.exe)!=(t.pid,t.started,t.exe):raise DesktopError('窗口所属进程已改变，拒绝继续')
        return x
    def escape(self):return bool(self.u.GetAsyncKeyState(27)&0x8000)
    def foreground(self,t):
        self.same(t)
        if self.u.GetForegroundWindow()!=t.hwnd:raise DesktopError('焦点离开已批准窗口；已停止，避免操作其他程序')
    def focus(self,t):
        self.same(t)
        if self.u.IsIconic(t.hwnd):self.u.ShowWindowAsync(t.hwnd,9)
        self.u.SetForegroundWindow(t.hwnd)
        for _ in range(57):
            if self.u.GetForegroundWindow()==t.hwnd:return
            time.sleep(.08)
        raise DesktopError('Windows 未允许切换到目标窗口；请不要切换到其他程序，重新选择目标后再试')
    def open_note(self,check):
        import subprocess
        root=Path(os.environ['SystemRoot'])
        exe=root/'System32'/'notepad.exe'
        if not exe.is_file():raise DesktopError('系统没有可用的记事本')
        before={(w.hwnd,w.pid,w.started) for w in self.windows()}
        subprocess.Popen([str(exe)],shell=False,close_fds=True)
        for _ in range(48):
            check()
            windows=[w for w in self.windows() if w.exe in NOTE and (w.hwnd,w.pid,w.started) not in before]
            if len(windows)==1:return windows[0]
            time.sleep(.16)
        raise DesktopError('没发现唯一的新记事本窗体。已有记事本可能按设置打开了新标签；未向已有文档输入。')
    def cursor_click(self,t,x,y):
        self.foreground(t)
        r=W.RECT();c=W.RECT();o=W.POINT()
        if not self.u.GetWindowRect(t.hwnd,C.byref(r)) or not self.u.GetClientRect(t.hwnd,C.byref(c)) or not self.u.ClientToScreen(t.hwnd,C.byref(o)):
            raise DesktopError('无法确认窗口位置')
        px=r.left+int((r.right-r.left-1)*x);py=r.top+int((r.bottom-r.top-1)*y)
        if not(o.x+4<=px<o.x+c.right-4 and o.y+4<=py<o.y+c.bottom-4):raise DesktopError('只允许点击目标窗口的客户区，不允许点标题栏或系统按钮')
        if self.u.GetAncestor(self.u.WindowFromPoint(W.POINT(px,py)),2)!=t.hwnd:raise DesktopError('点击位置被其他窗口遮挡，已停止')
        if not self.u.SetCursorPos(px,py):raise DesktopError('系统没有移动鼠标')
        self.foreground(t)
        if self.u.GetAncestor(self.u.WindowFromPoint(W.POINT(px,py)),2)!=t.hwnd:raise DesktopError('鼠标位置的目标已改变，已停止')
        a=Input(type=0);b=Input(type=0);a.u.mouse.flags=2;b.u.mouse.flags=4
        self._send([a,b])
    def _send(self,events):
        if not events:return
        a=(Input*len(events))(*events)
        if self.u.SendInput(len(a),a,C.sizeof(Input))!=len(a):raise DesktopError('Windows 没有接受全部输入；可能窗口权限较高，已停止')
    @staticmethod
    def _keys(vk=0,scan=0,flags=0):
        return [Input(type=1,u=Fields(key=Keyboard(vk,scan,flags|up,0,0))) for up in (0,2)]
    def _focus(self,t):
        self.foreground(t)
        ti,_=self.thread(t.hwnd);g=Gui(size=C.sizeof(Gui))
        if not self.u.GetGUIThreadInfo(ti,C.byref(g)) or not g.focus or self.u.GetAncestor(g.focus,2)!=t.hwnd:raise DesktopError('无法确认键盘焦点归属')
        name=C.create_unicode_buffer(180);self.u.GetClassNameW(g.focus,name,len(name))
        return g.focus,name.value.casefold()
    def _editable(self,t):
        h,name=self._focus(t)
        if not any(x in name for x in ('richedit','edit','scintilla')) or 'password' in name or (self.u.GetWindowLongW(h,-16)&0x20):
            raise DesktopError('焦点不是支持的文本编辑区（或是保密输入框）；先在目标窗口选择正文编辑区')
        return h
    def text(self,t,text,check):
        origin=self._editable(t)
        text=normalized(text)
        if '\n' in text and t.exe not in NOTE:raise DesktopError('多行输入只在记事本中支持，其他编辑框不发送回车')
        for char in text:
            check()
            if self._editable(t)!=origin:raise DesktopError('输入框焦点在操作过程中变化，已停止')
            if char=='\n': self._send(self._keys(vk=13));continue
            enc=char.encode('utf-16-le','strict');arr=[]
            for i in range(0,len(enc),2):arr+=self._keys(scan=int.from_bytes(enc[i:i+2],'little'),flags=4)
            self._send(arr)
    def key(self,t,key):
        self._focus(t);self._send(self._keys(vk=KEYS[key],flags=1 if key!='Tab' else 0))
    def verify_text(self,t,text):
        if t.exe not in NOTE:raise DesktopError('实际内容回读目前只支持记事本编辑区')
        h=self._editable(t);result=UPTR()
        if not self.u.SendMessageTimeoutW(h,0x000E,0,0,2,500,C.byref(result)):raise DesktopError('记事本不支持内容回读或没有及时回应')
        size=result.value
        if not size or size>120000:raise DesktopError('记事本内容为空或超出安全回读范围')
        buf=C.create_unicode_buffer(size+1)
        if not self.u.SendMessageTimeoutW(h,0x000D,len(buf),C.addressof(buf),2,500,C.byref(result)):raise DesktopError('未能回读记事本正文')
        if normalized(text) not in normalized(buf.value):raise DesktopError('没有在实际记事本正文里验证到预期文本')
    def screenshot(self,t):
        from PIL import ImageGrab
        self.same(t);r=W.RECT()
        if self.u.IsIconic(t.hwnd) or not self.u.GetWindowRect(t.hwnd,C.byref(r)) or not 1<(r.right-r.left)*(r.bottom-r.top)<=16_000_000:raise DesktopError('目标窗口已最小化或尺寸不支持')
        try:
            with ImageGrab.grab(window=t.hwnd) as im:
                self.same(t)
                if im.getbbox() is None:raise DesktopError('该应用没有提供可用的窗口预览')
                im.thumbnail((1400,950));b=io.BytesIO();im.save(b,format='PNG')
                return b.getvalue(),[r.left,r.top,r.right,r.bottom]
        except OSError as exc:raise DesktopError('Windows 没能捕获此窗口') from exc
    def bounds(self,t):
        self.same(t)
        r=W.RECT()
        if not self.u.GetWindowRect(t.hwnd,C.byref(r)):raise DesktopError('无法确认窗口几何位置')
        return [r.left,r.top,r.right,r.bottom]

class Controller:
    def __init__(self,driver=None):
        self.driver=driver;self.enabled=False;self.generation=0;self.pending={};self.claimed={};self.lock=threading.RLock();self.run_lock=threading.Lock()
    @property
    def available(self):return self.driver is not None
    def gate(self):
        if not self.available:raise DesktopError('请从 Windows 便携包打开独立窗体；当前环境无法控制电脑')
        if not self.enabled:raise DesktopError('请先打开本机电脑控制开关')
    def switch(self,on):
        with self.lock:
            if on and not self.available:raise DesktopError('当前没有受支持的 Windows 桌面驱动')
            if self.enabled!=on or not on:
                self.generation+=1;self.enabled=on;self.pending.clear();self.claimed.clear()
            return self.generation
    def pick(self,id):
        self.gate()
        for w in self.driver.windows():
            if w.identifier==id:return w
        raise DesktopError('未找到允许操作的目标窗口，请刷新列表')
    def make(self,data,preview=None):
        with self.lock:
            self.gate()
            for id,p in list(self.pending.items()):
                if p[0].until<time.monotonic():self.pending.pop(id,None)
            target=None if data.target=='new-note' else self.pick(data.target)
            has_click=any(a.type=='click' for a in data.actions)
            if has_click and (not target or not preview or preview[0]!=target.identifier or preview[1]!=target.started or preview[2]!=self.driver.bounds(target)):
                raise DesktopError('点击计划须先预览同一个窗口；窗口位置变动后须重新预览')
            if any(a.type=='verify' for a in data.actions) and target and target.exe not in NOTE:
                raise DesktopError('内容回读只支持记事本；其他办公软件可执行但不能自动声明写入成功')
            if len(self.pending)>15:raise DesktopError('待批准的计划过多，请关闭开关清空后再开')
            id=secrets.token_urlsafe(22);title=target.label() if target else '新开的 Windows 记事本'
            a=Approved(target,data.model_copy(deep=True),time.monotonic()+75,self.generation)
            self.pending[id]=(a,preview[2] if has_click else None)
            return id,title,75
    def approve(self,id,job,project,thread):
        with self.lock:
            self.gate()
            got=self.pending.get(id)
            if not got:raise DesktopError('计划不存在、已使用或已撤销')
            a,bounds=got
            if a.until<time.monotonic() or a.generation!=self.generation:raise DesktopError('计划已过期，请重新确认')
            if (a.draft.project,a.draft.thread)!=(project,thread):raise DesktopError('计划与当前项目或对话不匹配')
            del self.pending[id]
            self.claimed[job]=(a,bounds)
    def abandon(self,job):
        with self.lock:self.claimed.pop(job,None)
    def run(self,job,checkpoint,report):
        with self.lock:
            self.gate()
            got=self.claimed.pop(job,None)
        if not got:raise DesktopError('找不到一次性授权；桌面动作不会自动恢复或重试')
        a,bounds=got
        if a.until<time.monotonic():raise DesktopError('授权已过期，请重新确认')
        if not self.run_lock.acquire(blocking=False):raise DesktopError('已有桌面计划在执行，未发送任何输入')
        def check():
            checkpoint()
            if self.generation!=a.generation or not self.enabled:raise DesktopError('电脑控制已关闭，停止剩余步骤')
            if self.driver.escape():raise DesktopError('已按 Esc 停止剩余步骤')
            if a.until<time.monotonic():raise DesktopError('授权时限结束，剩余步骤未执行')
        try:
            check()
            t=a.window or self.driver.open_note(check)
            if not a.window:report(-1,'done','已确认新开的记事本窗口')
            self.driver.focus(t)
            verified=False
            for i,s in enumerate(a.draft.actions):
                check()
                label={'focus':'切换窗口','click':'单击目标位置','type':'向编辑区发送文本','key':'按导航键','press':'按导航键','wait':'等待','verify':'回读并核对真实正文'}[s.type]
                report(i,'running',label)
                try:
                    if s.type=='focus':self.driver.focus(t)
                    elif s.type=='click':
                        if self.driver.bounds(t)!=bounds:raise DesktopError('窗口几何位置已变化，未点击')
                        self.driver.cursor_click(t,s.x,s.y)
                    elif s.type=='type':self.driver.text(t,s.text,check)
                    elif s.type in ('key','press'):self.driver.key(t,s.key)
                    elif s.type=='verify':self.driver.verify_text(t,s.text);verified=True
                    else:
                        till=time.monotonic()+s.seconds
                        while time.monotonic()<till:
                            check();self.driver.foreground(t);time.sleep(.05)
                except Exception:
                    report(i,'failed',label);raise
                report(i,'done',label)
            return len(a.draft.actions),verified
        finally:self.run_lock.release()
