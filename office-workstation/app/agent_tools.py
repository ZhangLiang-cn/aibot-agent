"""Constrained office tool adapters. No model output is interpreted as code."""
from __future__ import annotations
import re, io, zipfile, ipaddress, socket, http.client, ssl
from html.parser import HTMLParser
from urllib.parse import urlsplit
from pathlib import Path
from collections import Counter
from .docflow import codecs
from . import office

def infer(prompt, mode, files):
    if mode not in ('auto','chat'): return mode
    p=prompt.lower()
    suffixes={Path(f['name']).suffix.lower() for f in files}
    if not p.strip() or mode=='chat':return 'chat'
    if re.search(r'https://[^\s]+',p) and re.search(r'读取|提取|整理|调研|摘要|浏览|打开',p):return 'webread'
    if suffixes and re.search(r'(?:压缩|归档).{0,12}(?:zip|附件|打包)|打包|zip包',p):return 'archive'
    if suffixes=={'.pdf'} and len(files)>=2 and re.search(r'合并|拼接',p):return 'pdfmerge'
    if suffixes=={'.pdf'} and re.search(r'全文|全部文字|逐页|所有文字|全篇',p) and re.search(r'word|docx',p) and not re.search(r'总结|总结成|摘要|分析|对比|比较|报告|提炼|翻译',p):return 'pdfword'
    if suffixes and re.search(r'转成|转为|转换|导出为',p) and re.search(r'word|docx|excel|xlsx|pptx|ppt',p):return 'convert'
    if suffixes and ('合同' in p or any('合同' in f['name'] for f in files)) and re.search(r'明细|汇总|供应商|金额|提取',p):return 'contracts'
    if suffixes and suffixes<={'.csv','.xlsx'} and re.search(r'分析|统计|清洗|缺失|汇总',p):return 'data'
    if suffixes and re.search(r'清单|盘点|列出文件|文件属性',p):return 'inventory'
    if suffixes and re.search(r'摘录|摘出|保留出处',p):return 'digest'
    if not files and re.search(r'制作|生成|写入|整理',p) and re.search(r'幻灯片|ppt',p):return 'slides'
    if not files and re.search(r'写入|排版|制作',p) and re.search(r'word|docx',p):return 'word'
    return 'chat'

def requested_ext(p):
    p=p.lower()
    if re.search(r'xlsx|excel',p):return '.xlsx'
    if re.search(r'pptx|ppt|幻灯片',p):return '.pptx'
    return '.docx'

def convert(path,output):
    if path.suffix.lower() not in codecs.SUPPORTED:raise ValueError('文档中心转换仅支持 PDF、Word、Excel 和 PPT 原件')
    if path.suffix.lower() in {'.xlsx','.docx','.pptx'}: office.guard_zip(path)
    ir=codecs.decode(path,ocr=False,max_pages=50,max_rows=1200)
    if not ir.plain_text().strip():raise ValueError('没有可转换的正文或表格')
    # Do not propagate formulas or links from untrusted documents.
    for b in ir.blocks:
        if b.type=='paragraph' and output.suffix=='.xlsx' and b.text.startswith('='): b.text="'"+b.text
        if b.table:
            for row in b.table.rows:
                for c in row:
                    if c.formula:
                        c.formula=None
                    c.text=str(c.text or '')[:12000]
    codecs.encode(ir,output)
    out=codecs.decode(output,ocr=False,max_pages=50,max_rows=1200)
    if not out.plain_text().strip():raise ValueError('转换结果复读后没有有效内容')
    return ir.stats(),out.stats()

class Text(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True);self.hidden=0;self.lines=[]
    def handle_starttag(self,tag,attrs):
        if tag in {'script','style','noscript','svg','form','nav','footer','template'}:self.hidden+=1
        if tag in {'p','li','h1','h2','h3','tr','title','br','section','article'}: self.lines.append('\n')
    def handle_endtag(self,tag):
        if tag in {'script','style','noscript','svg','form','nav','footer','template'}:self.hidden=max(0,self.hidden-1)
    def handle_data(self,data):
        if not self.hidden and data.strip(): self.lines.append(' '.join(data.split())+' ')
    def result(self):return '\n'.join(x.strip() for x in ''.join(self.lines).splitlines() if x.strip())

class PinnedHTTPS(http.client.HTTPSConnection):
    def __init__(self,host,ip):
        super().__init__(host,timeout=12,context=ssl.create_default_context());self._ip=ip
    def connect(self):
        raw=socket.create_connection((self._ip,443),self.timeout)
        self.sock=self._context.wrap_socket(raw,server_hostname=self.host)
def read_web(p):
    urls=re.findall(r'https://[^\s<>，。；、）]+',p)
    if len(urls)!=1:raise ValueError('一项网页任务只读取你明确提供的一条 HTTPS 链接')
    url=urls[0].rstrip('.,;!?')
    u=urlsplit(url)
    if not u.hostname or u.username or u.password or u.port not in (None,443):raise ValueError('只支持无凭据的公开 HTTPS 地址')
    host=u.hostname.encode('idna').decode()
    if len(url)>2048 or not re.fullmatch(r'[a-zA-Z0-9.-]+',host) or '.' not in host:raise ValueError('需要公开 HTTPS 域名')
    try:resolved=[x[4][0] for x in socket.getaddrinfo(host,443,type=socket.SOCK_STREAM)]
    except OSError as e:raise ValueError('未能解析公开网站域名，请检查网络或内网访问策略') from e
    if not resolved or any(not ipaddress.ip_address(ip).is_global for ip in resolved):raise ValueError('网页读取不能访问私有地址、内网或本机服务')
    path=u.path or '/'
    if u.query:path+='?'+u.query
    conn=PinnedHTTPS(host,resolved[0])
    try:
        conn.request('GET',path,headers={'User-Agent':'AIBOT-WorkStation/0.2 ReadOnly','Accept':'text/html,text/plain','Accept-Encoding':'identity'})
        r=conn.getresponse()
        if r.status!=200:raise ValueError(f'网页返回 HTTP {r.status}。不会自动跟随跨站跳转或登录。')
        ctype=r.headers.get_content_type()
        if ctype not in {'text/html','text/plain'} or r.headers.get('Content-Encoding','identity')!='identity':raise ValueError('仅支持公开 HTML 或纯文本页面')
        b=r.read(750001)
        if len(b)>750000:raise ValueError('页面超过 750 KB 读取上限')
        s=b.decode(r.headers.get_content_charset() or 'utf-8',errors='replace')
        if ctype=='text/html':
            parser=Text();parser.feed(s);s=parser.result()
        if not s.strip():raise ValueError('公开页面没有可阅读正文，可能需要浏览器交互')
        return url,s[:22000]
    except (OSError,http.client.HTTPException) as e:
        raise ValueError('无法建立公开 HTTPS 连接，请检查网络、证书及网站访问策略') from e
    finally:conn.close()
