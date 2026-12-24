"""Serves the archives of pack.sh as an npm registry: python3 registry.py <folder> <port>.

It lets a new project install @tarvajs packages as from npm, before they are published. Put
`@tarvajs:registry=http://127.0.0.1:<port>/` in the project's .npmrc.
"""

import base64
import hashlib
import json
import sys
import tarfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import unquote

folder, port = Path(sys.argv[1]), int(sys.argv[2])
archives, packages = {}, {}
for path in folder.glob("*.tgz"):
    raw = path.read_bytes()
    with tarfile.open(path) as archive:
        manifest = json.load(archive.extractfile("package/package.json"))
    manifest["dist"] = {
        "tarball": f"http://127.0.0.1:{port}/-/{path.name}",
        "integrity": "sha512-" + base64.b64encode(hashlib.sha512(raw).digest()).decode(),
    }
    version, made = manifest["version"], "2026-01-01T00:00:00.000Z"
    archives[f"-/{path.name}"] = raw
    packages[manifest["name"]] = json.dumps({
        "name": manifest["name"],
        "dist-tags": {"latest": version},
        "versions": {version: manifest},
        "time": {"created": made, "modified": made, version: made},
    }).encode()


class Registry(BaseHTTPRequestHandler):
    def do_GET(self):
        name = unquote(self.path)[1:]
        body = archives.get(name) or packages.get(name)
        self.send_response(200 if body else 404)
        self.send_header("content-type", "application/octet-stream" if name in archives else "application/json")
        self.send_header("content-length", str(len(body or b"")))
        self.end_headers()
        self.wfile.write(body or b"")

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("127.0.0.1", port), Registry).serve_forever()
