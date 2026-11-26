#!/usr/bin/env python3
"""Call tools on a freshly started movebank-mirror-mcp over stdio, without restarting Claude Code.

One server process for all calls: initialize, then one tools/call per call. Per call n, into the
output directory: the text as <n>.json (pretty-printed) or <n>.txt (not JSON), each image block
(render_map) as <n>.png (<n>-<k>.png when there are several), any other content block as
<n>-other.json, a protocol error as <n>.error.json. The server's stderr goes to server.log.
Prints the server command, then one line per call: tool, time, text and image sizes, files.
Exit code 1 when a call fails (isError, protocol error, timeout, server gone), else 0.

Usage:
    scripts/mcpc.py [--outdir DIR] [--server CMD] [--timeout S] TOOL [ARGS_JSON] [TOOL [ARGS_JSON] ...]
    scripts/mcpc.py --calls calls.json        # [["count_by", {"entity": "studies", ...}], ...]

Examples:
    export MOVEBANK_MIRROR_DIR=/var/lib/mvb
    scripts/mcpc.py mirror_overview
    scripts/mcpc.py search '{"query":"albatross Galapagos"}' get_study '{"study_id":2911040}'
    scripts/mcpc.py --outdir /tmp/maps render_map '{"layers":"deaths","taxon":"Ciconia"}'

The server is, unless --server is given, the newer of the boot jar in build/libs (./gradlew bootJar)
and the installDist binary (./gradlew installDist). MOVEBANK_MIRROR_DIR must be set. The output
directory must be new or empty, so no file from an earlier run can be mistaken for a result.
"""
import argparse
import base64
import glob
import json
import os
import queue
import shlex
import subprocess
import sys
import tempfile
import threading
import time

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def java():
    home = os.environ.get("JAVA_HOME")
    return os.path.join(home, "bin", "java") if home else "java"


def default_server():
    """The newer of boot jar and installDist; their ages are compared by the application jar inside."""
    candidates = []
    jars = [j for j in glob.glob(os.path.join(REPO, "build", "libs", "*.jar")) if not j.endswith("-plain.jar")]
    if jars:
        jar = max(jars, key=os.path.getmtime)
        candidates.append((os.path.getmtime(jar), [java(), "-jar", jar, "--stdio"]))
    install = os.path.join(REPO, "build", "install", "movebank-mirror-mcp")
    binary = os.path.join(install, "bin", "movebank-mirror-mcp")
    app_jars = glob.glob(os.path.join(install, "lib", "movebank-mirror-mcp*.jar"))
    if os.access(binary, os.X_OK) and app_jars:
        candidates.append((max(os.path.getmtime(j) for j in app_jars), [binary, "--stdio"]))
    if not candidates:
        sys.exit("no server found: run ./gradlew bootJar (or installDist), or pass --server")
    return max(candidates, key=lambda c: c[0])[1]


def parse_calls(args):
    if args.calls:
        if args.call:
            sys.exit("give calls either with --calls or on the command line, not both")
        with open(args.calls, encoding="utf-8") as f:
            return [(c[0], c[1] if len(c) > 1 else {}) for c in json.load(f)]
    calls, rest = [], list(args.call)
    while rest:
        tool = rest.pop(0)
        arguments = {}
        if rest and rest[0].lstrip().startswith("{"):
            arguments = json.loads(rest.pop(0))
        calls.append((tool, arguments))
    if not calls:
        sys.exit("nothing to call: give TOOL [ARGS_JSON] ... or --calls FILE")
    return calls


class ServerGone(Exception):
    pass


class Server:
    def __init__(self, cmd, log_path):
        self.log = open(log_path, "w", encoding="utf-8")
        self.log_path = log_path
        self.proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=self.log, text=True, encoding="utf-8", bufsize=1)
        self.lines = queue.Queue()
        threading.Thread(target=self._read, daemon=True).start()
        self.next_id = 1

    def _read(self):
        for line in self.proc.stdout:
            self.lines.put(line)
        self.lines.put(None)

    def send(self, msg):
        try:
            self.proc.stdin.write(json.dumps(msg) + "\n")
            self.proc.stdin.flush()
        except (BrokenPipeError, OSError) as e:
            raise ServerGone(f"can't write to the server: {e}")

    def request(self, method, params, timeout):
        rid = self.next_id
        self.next_id += 1
        self.send({"jsonrpc": "2.0", "id": rid, "method": method, "params": params})
        deadline = time.monotonic() + timeout
        while True:
            left = deadline - time.monotonic()
            if left <= 0:
                raise TimeoutError(f"no answer within {timeout:g} s")
            try:
                line = self.lines.get(timeout=left)
            except queue.Empty:
                continue
            if line is None:
                self.lines.put(None)  # stay "gone" for later calls
                raise ServerGone(f"server exited (code {self.proc.wait()})")
            try:
                msg = json.loads(line)
            except json.JSONDecodeError:
                continue  # not JSON-RPC (should not happen on stdout in stdio mode)
            if msg.get("id") == rid:
                return msg

    def log_tail(self, n=15):
        self.log.flush()
        with open(self.log_path, encoding="utf-8", errors="replace") as f:
            return "".join(f.readlines()[-n:])

    def close(self):
        try:
            self.proc.stdin.close()
        except OSError:
            pass
        try:
            self.proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            self.proc.kill()
        self.log.close()


def write(path, data):
    mode, kw = ("wb", {}) if isinstance(data, bytes) else ("w", {"encoding": "utf-8"})
    with open(path, mode, **kw) as f:
        f.write(data)
    return path


def save(outdir, n, result):
    """Writes the call's content blocks; returns (files, text bytes, image bytes)."""
    files, text_bytes, image_bytes = [], 0, 0
    content = result.get("content", [])
    texts = [b["text"] for b in content if b.get("type") == "text"]
    images = [b for b in content if b.get("type") == "image"]
    others = [b for b in content if b.get("type") not in ("text", "image")]
    if texts:
        text = "\n".join(texts)
        text_bytes = len(text.encode("utf-8"))
        try:
            files.append(write(os.path.join(outdir, f"{n}.json"),
                               json.dumps(json.loads(text), indent=2, ensure_ascii=False) + "\n"))
        except json.JSONDecodeError:
            files.append(write(os.path.join(outdir, f"{n}.txt"), text + "\n"))
    for k, block in enumerate(images, 1):
        data = base64.b64decode(block["data"])
        image_bytes += len(data)
        files.append(write(os.path.join(outdir, f"{n}.png" if len(images) == 1 else f"{n}-{k}.png"), data))
    if others:
        files.append(write(os.path.join(outdir, f"{n}-other.json"), json.dumps(others, indent=2) + "\n"))
    return files, text_bytes, image_bytes


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    p.add_argument("call", nargs="*", help="TOOL [ARGS_JSON], repeated")
    p.add_argument("--calls", help="JSON file with [[tool, args], ...]")
    p.add_argument("--outdir", help="where to write the results, new or empty (default: a new temp directory)")
    p.add_argument("--server", help="server command line (default: the newer of boot jar and installDist)")
    p.add_argument("--timeout", type=float, default=600, help="seconds per call (default 600)")
    p.add_argument("--start-timeout", type=float, default=120, help="seconds for the server to start (default 120)")
    args = p.parse_args()
    sys.stdout.reconfigure(line_buffering=True)  # keep our lines in order with stderr when piped

    calls = parse_calls(args)
    if not os.environ.get("MOVEBANK_MIRROR_DIR") and not args.server:
        sys.exit("MOVEBANK_MIRROR_DIR is not set")
    if args.outdir:
        os.makedirs(args.outdir, exist_ok=True)
        if os.listdir(args.outdir):
            sys.exit(f"{args.outdir} is not empty: give a new or empty directory")
        outdir = args.outdir
    else:
        outdir = tempfile.mkdtemp(prefix="mcpc-")
    cmd = shlex.split(args.server) if args.server else default_server()
    print("server:", shlex.join(cmd))

    server = Server(cmd, os.path.join(outdir, "server.log"))
    failed = 0
    try:
        t0 = time.monotonic()
        try:
            init = server.request("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                                 "clientInfo": {"name": "mcpc.py", "version": "1"}},
                                  args.start_timeout)
            if "error" in init:
                raise ServerGone(f"initialize failed: {init['error']}")
            server.send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        except (TimeoutError, ServerGone) as e:
            print(f"server did not start: {e}\n--- server.log (tail) ---\n{server.log_tail()}", file=sys.stderr)
            sys.exit(1)
        print(f"up in {time.monotonic() - t0:.1f} s; results in {outdir}")
        for n, (tool, arguments) in enumerate(calls, 1):
            t = time.monotonic()
            try:
                msg = server.request("tools/call", {"name": tool, "arguments": arguments}, args.timeout)
            except (TimeoutError, ServerGone) as e:
                failed += 1
                print(f"{n} {tool}: FAILED after {time.monotonic() - t:.1f} s: {e}")
                if isinstance(e, ServerGone):
                    print(f"--- server.log (tail) ---\n{server.log_tail()}", file=sys.stderr)
                    skipped = len(calls) - n
                    if skipped:
                        print(f"{skipped} call(s) after it not run")
                    break
                continue  # a late answer to this call carries its id and is skipped by the next request
            dt = time.monotonic() - t
            if "error" in msg:
                failed += 1
                path = write(os.path.join(outdir, f"{n}.error.json"), json.dumps(msg["error"], indent=2) + "\n")
                print(f"{n} {tool}: PROTOCOL ERROR after {dt:.1f} s -> {path}")
                continue
            result = msg["result"]
            files, text_bytes, image_bytes = save(outdir, n, result)
            flag = " isError" if result.get("isError") else ""
            failed += 1 if flag else 0
            sizes = f"text {text_bytes:,} B" + (f", image {image_bytes:,} B" if image_bytes else "")
            print(f"{n} {tool}: {dt:.1f} s, {sizes}{flag} -> {', '.join(files) or '(no content)'}")
    finally:
        server.close()
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
