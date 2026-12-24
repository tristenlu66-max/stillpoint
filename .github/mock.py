# stand-in server for the emulator run: made-up code, made-up token
import http.server, json, time
class H(http.server.BaseHTTPRequestHandler):
    def do_POST(s):
        b=json.loads(s.rfile.read(int(s.headers['Content-Length'])))
        print('GOT',round(time.time()), json.dumps(b,ensure_ascii=False), flush=True)
        r={'token':'fake','viewer':'阿沉'} if b.get('action')=='pair' else {'saved':1}
        d=json.dumps(r).encode(); s.send_response(200); s.send_header('Content-Length',str(len(d))); s.end_headers(); s.wfile.write(d)
    def log_message(s,*a): pass
http.server.ThreadingHTTPServer(('0.0.0.0',8099),H).serve_forever()
