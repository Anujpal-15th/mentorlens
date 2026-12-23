"""Dev server for the frontend: python frontend/serve.py [--port 5173]"""
import argparse
import os
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer


class Handler(SimpleHTTPRequestHandler):
    # Set here because Windows can map .js to text/plain, which browsers refuse for modules.
    extensions_map = {**SimpleHTTPRequestHandler.extensions_map, '.js': 'text/javascript'}

    def send_error(self, code, message=None, explain=None):
        if code != 404:
            return super().send_error(code, message, explain)
        with open(os.path.join(self.directory, '404.html'), 'rb') as f:
            page = f.read()
        self.send_response(404)
        self.send_header('Content-Type', 'text/html; charset=utf-8')
        self.send_header('Content-Length', str(len(page)))
        self.end_headers()
        if self.command != 'HEAD':
            self.wfile.write(page)

    def end_headers(self):
        self.send_header('Cache-Control', 'no-cache')  # revalidate, so modules are never stale
        super().end_headers()


class Server(ThreadingHTTPServer):
    allow_reuse_address = os.name != 'nt'  # on Windows it would let two servers share the port


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=5173)
    port = parser.parse_args().port
    handler = partial(Handler, directory=os.path.dirname(os.path.abspath(__file__)))
    with Server(('127.0.0.1', port), handler) as server:
        print(f'MentorLens frontend: http://localhost:{port}/', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
