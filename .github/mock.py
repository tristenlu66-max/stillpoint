# stand-in server for the emulator run: made-up code, made-up token
import http.server, json, time
class H(http.server.BaseHTTPRequestHandler):
    def do_POST(s):
        b=json.loads(s.rfile.read(int(s.headers['Content-Length'])))
        print(time.time(), json.dumps(b,ensure_ascii=False), flush=True)
        if b.get('action')=='pair': ok=b['code']=='TEST-CODE'; st=200 if ok else 403; r={'token':'fake','viewer':'阿沉'} if ok else {'error':'bad_code'}
        else: st=200 if s.headers.get('X-Phone-Token')=='fake' else 401; r={'saved':len(b['sessions'])}
        d=json.dumps(r).encode(); s.send_response(st); s.send_header('Content-Length',str(len(d))); s.end_headers(); s.wfile.write(d)
    def log_message(s,*a): pass
http.server.ThreadingHTTPServer(('0.0.0.0',8099),H).serve_forever()
