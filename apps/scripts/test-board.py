#!/usr/bin/env python3
"""Spustí tabuli v Chromu tak, jak běží ve WebView (host.html + shim.js + board.js), a ověří, že se něco vykreslilo.
Nativní most (BoardHost.Bridge) napodobuje synchronními dotazy na tenhle server. Použití: test-board.py obrázek.png"""
import base64, gzip, http.server, json, os, subprocess, shutil, sys, tempfile, threading, urllib.parse, zlib, struct
A = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'odjezdy', 'src', 'main', 'assets')
CONFIG = json.dumps({"stop": {"name": "Ústí nad Labem, Mírové nám.", "ids": ["CIS-49806"]}, "favorites": [], "brightness": 1})
LOG = []
BRIDGE = '''<script>(()=>{const c=(m,...a)=>{const x=new XMLHttpRequest();x.open('POST','/__native/'+m,false);x.send(JSON.stringify(a));return JSON.parse(x.responseText)};
window.Native=Object.fromEntries('args readText readGz exists list isDir readBase64 fileLoad fileSave fileDelete meminfo ip exit log'.split(' ').map(m=>[m,(...a)=>c(m,...a)]));
addEventListener('error',e=>Native.log('CHYBA '+e.message));addEventListener('unhandledrejection',e=>Native.log('CHYBA '+(e.reason&&e.reason.stack||e.reason)))})()</script>'''
def path(p):
    f = os.path.realpath(os.path.join(A, p.lstrip('/')))
    return f if f.startswith(os.path.realpath(A)) else ''
def native(m, a):
    f = path(a[0]) if a and isinstance(a[0], str) and m in ('readText', 'readGz', 'exists', 'list', 'isDir', 'readBase64') else ''
    if m == 'args': return json.dumps(['--no-menu'])
    if m == 'readText': return open(f, encoding='utf-8').read() if os.path.isfile(f) else None
    if m == 'readGz': return gzip.open(f, 'rt', encoding='utf-8').read() if os.path.isfile(f) else None
    if m == 'exists': return os.path.exists(f)
    if m == 'list': return json.dumps(sorted(os.listdir(f)) if os.path.isdir(f) else [])
    if m == 'isDir': return os.path.isdir(f)
    if m == 'readBase64': return base64.b64encode(open(f, 'rb').read()).decode() if os.path.isfile(f) else None
    if m == 'fileLoad': return CONFIG if a[0].endswith('config.json') else None
    if m == 'log': LOG.append(str(a[0])); print('  ', str(a[0])[:200])
    return '' if m in ('meminfo', 'ip') else None
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def out(self, code, body, t='application/octet-stream'):
        self.send_response(code); self.send_header('Content-Type', t); self.send_header('Content-Length', str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_POST(self):
        a = json.loads(self.rfile.read(int(self.headers['Content-Length'])) or '[]')
        self.out(200, json.dumps(native(self.path.rsplit('/', 1)[1], a)).encode(), 'application/json')
    def do_GET(self):
        p = urllib.parse.urlparse(self.path).path; f = path(p)
        if not os.path.isfile(f): return self.out(404, b'')
        b = open(f, 'rb').read()
        if p == '/host.html': b = b.replace(b'<script', BRIDGE.encode() + b'<script', 1)
        self.out(200, b, {'html': 'text/html; charset=utf-8', 'js': 'application/javascript; charset=utf-8'}.get(p.rsplit('.', 1)[-1], 'application/octet-stream'))
out = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else 'board.png')
srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
chrome = os.environ.get('CHROME') or shutil.which('google-chrome') or shutil.which('chromium') or 'chromium'
with tempfile.TemporaryDirectory() as t:
    subprocess.run([chrome, '--headless', '--no-sandbox', '--disable-gpu', '--hide-scrollbars', '--disable-web-security', '--user-data-dir=' + t, '--window-size=1280,720',
                    '--virtual-time-budget=20000', '--screenshot=' + out, f'http://127.0.0.1:{srv.server_port}/host.html'], timeout=120, stderr=subprocess.DEVNULL)
bad = [l for l in LOG if 'CHYBA' in l or 'fatal' in l.lower()]
size = os.path.getsize(out) if os.path.exists(out) else 0
print(f'obrázek {size} B, řádků záznamu {len(LOG)}')
if bad: sys.exit('Tabule hlásí chybu: ' + bad[0][:300])
if not LOG: sys.exit('Tabule se vůbec nespustila')
if size < 15000: sys.exit('Obrazovka je prázdná')
print('OK, tabule se kreslí')
