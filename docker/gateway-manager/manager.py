"""
MomentumDesk gateway manager: starts and stops one IBKR Client Portal gateway container per user.

This is the only container with access to the Docker socket (which amounts to root on the host), so it does as little
as possible: the backend may only ask it to start, stop or list gateways for a numeric user id. The image, network,
resource limits and security options are fixed here and in the environment; nothing in a request can change them.

API (bearer token from the Docker secret GATEWAY_MANAGER_TOKEN_FILE; internal network only, no published port):
  POST   /gateways/<user>   start (idempotent)        -> {"user": 5, "host": "momentumdesk-ibkr-5", "running": true}
  DELETE /gateways/<user>   stop and remove            -> {"user": 5, "running": false}
  GET    /gateways          list managed containers    -> [{"user": 5, "host": "...", "running": true}]
  GET    /health            liveness (no token)
"""
import hmac
import http.client
import json
import os
import re
import socket
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import quote

IMAGE = os.environ.get("GATEWAY_IMAGE", "momentumdesk-ibkr-gateway:latest")
NETWORK = os.environ.get("GATEWAY_NETWORK", "momentumdesk_ibkr")
MEMORY = int(os.environ.get("GATEWAY_MEMORY_MB", "384")) * 1024 * 1024
PREFIX = "momentumdesk-ibkr-"  # must match IbkrGateways.HOST_PREFIX in the backend
LABEL = "momentumdesk.gateway"
SOCKET = os.environ.get("DOCKER_SOCKET", "/var/run/docker.sock")
USER_RE = re.compile(r"^[1-9][0-9]{0,9}$")


def read_token():
    path = os.environ.get("GATEWAY_MANAGER_TOKEN_FILE", "/run/secrets/gateway_manager_token")
    with open(path, encoding="utf-8") as f:
        token = f.read().strip()
    if len(token) < 32:
        sys.exit("gateway manager token is missing or too short")
    return token


TOKEN = read_token()


class UnixConnection(http.client.HTTPConnection):
    def __init__(self):
        super().__init__("localhost", timeout=60)

    def connect(self):
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.settimeout(60)
        self.sock.connect(SOCKET)


def docker(method, path, body=None):
    conn = UnixConnection()
    try:
        data = None if body is None else json.dumps(body).encode()
        headers = {"Content-Type": "application/json"} if data else {}
        conn.request(method, path, body=data, headers=headers)
        res = conn.getresponse()
        raw = res.read()
        try:
            parsed = json.loads(raw) if raw else None
        except ValueError:
            parsed = raw.decode(errors="replace")
        return res.status, parsed
    finally:
        conn.close()


def name(user):
    return PREFIX + user


def inspect(user):
    status, info = docker("GET", f"/containers/{name(user)}/json")
    return info if status == 200 else None


def remove(user):
    docker("POST", f"/containers/{name(user)}/stop?t=5")
    status, _ = docker("DELETE", f"/containers/{name(user)}?force=true")
    return status in (204, 404)


def start(user):
    info = inspect(user)
    if info and info.get("State", {}).get("Running"):
        return
    if info:  # stopped or from an older image: start fresh
        remove(user)
    spec = {
        "Image": IMAGE,
        "Hostname": name(user),
        "Labels": {LABEL: "1", "momentumdesk.user": user},
        "HostConfig": {
            "NetworkMode": NETWORK,
            "Memory": MEMORY,
            "MemorySwap": MEMORY,
            "PidsLimit": 512,
            "CapDrop": ["ALL"],
            "SecurityOpt": ["no-new-privileges:true"],
            "RestartPolicy": {"Name": "no"},
            "LogConfig": {"Type": "json-file", "Config": {"max-size": "5m", "max-file": "2"}},
        },
        "NetworkingConfig": {"EndpointsConfig": {NETWORK: {"Aliases": [name(user)]}}},
    }
    status, res = docker("POST", f"/containers/create?name={quote(name(user))}", spec)
    if status == 404:
        raise RuntimeError(f"image {IMAGE} not found: build it with 'docker compose build ibkr-gateway'")
    if status not in (201, 409):
        raise RuntimeError(f"create failed ({status}): {res}")
    status, res = docker("POST", f"/containers/{name(user)}/start")
    if status not in (204, 304):
        raise RuntimeError(f"start failed ({status}): {res}")


def listing():
    filters = quote(json.dumps({"label": [f"{LABEL}=1"]}))
    status, items = docker("GET", f"/containers/json?all=true&filters={filters}")
    if status != 200:
        raise RuntimeError(f"list failed ({status})")
    out = []
    for c in items:
        user = c.get("Labels", {}).get("momentumdesk.user", "")
        if USER_RE.match(user):
            out.append({"user": int(user), "host": name(user), "running": c.get("State") == "running"})
    return out


class Handler(BaseHTTPRequestHandler):
    server_version = "gateway-manager"

    def log_message(self, fmt, *args):
        sys.stderr.write("%s %s\n" % (self.command, fmt % args))

    def reply(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def authorized(self):
        got = self.headers.get("Authorization", "")
        return got.startswith("Bearer ") and hmac.compare_digest(got[7:].encode(), TOKEN.encode())

    def route(self, method):
        if method == "GET" and self.path == "/health":
            return self.reply(200, {"status": "UP"})
        if not self.authorized():
            return self.reply(401, {"error": "unauthorized"})
        try:
            if method == "GET" and self.path == "/gateways":
                return self.reply(200, listing())
            m = re.fullmatch(r"/gateways/([^/]+)", self.path)
            if not m or not USER_RE.match(m.group(1)):
                return self.reply(404, {"error": "not found"})
            user = m.group(1)
            if method == "POST":
                start(user)
                return self.reply(200, {"user": int(user), "host": name(user), "running": True})
            if method == "DELETE":
                remove(user)
                return self.reply(200, {"user": int(user), "running": False})
            return self.reply(405, {"error": "method not allowed"})
        except Exception as e:  # report, never crash the server
            sys.stderr.write(f"error: {e}\n")
            return self.reply(502, {"error": str(e)})

    def do_GET(self):
        self.route("GET")

    def do_POST(self):
        self.route("POST")

    def do_DELETE(self):
        self.route("DELETE")


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8090"))
    sys.stderr.write(f"gateway manager on :{port} (image {IMAGE}, network {NETWORK})\n")
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
