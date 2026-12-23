"""Runs the production FastAPI app with a loopback-only fake external model.

No production endpoint is patched. The real httpx transport, response validation,
normalization, priority rules and before/after image decoding execute normally.
"""
import argparse
import json
import os
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import uvicorn

state = {"duplicate": "MATCHES", "vision": "PASS", "target": None, "calls": []}
lock = threading.Lock()


class Provider(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body):
        data = json.dumps(body).encode()
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def do_GET(self):
        with lock:
            self.reply(200, {"calls": list(state["calls"])})

    def do_POST(self):
        data = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))))
        if self.path == "/control":
            with lock:
                state.update({k: v for k, v in data.items() if k in {"duplicate", "vision", "target"}})
                state["calls"] = []
            self.reply(200, {"configured": True})
            return
        with lock:
            mode = state["duplicate" if self.path == "/duplicates" else "vision"]
            target = state["target"]
            # Store no headers, keys, image bytes, tokens or personal metadata.
            state["calls"].append({"path": self.path, "mode": mode})
        if mode == "TIMEOUT":
            time.sleep(3)
        if mode == "ERROR":
            self.reply(503, {"error": "deterministic test failure"})
            return
        if self.path == "/duplicates":
            request = json.loads(data["messages"][-1]["content"])
            ids = [c["id"] for c in request["candidates"]]
            assert "beforePhotoUrl" not in request["draft"]
            assert "creator" not in request["draft"]
            candidate = target if target in ids else ids[0]
            if mode == "INVALID_ID":
                candidate = "ffffffff-ffff-ffff-ffff-ffffffffffff"
            result = {"status": mode if mode in {"NO_MATCH", "INSUFFICIENT_EVIDENCE"} else "MATCHES", "matches": []}
            if result["status"] == "MATCHES":
                result["matches"] = [{"id": candidate, "reason": "Fixture: cung mot o ga truoc so 20"}]
            if mode == "MALFORMED":
                result = {"status": "AUTO_MERGE", "matches": []}
        else:
            outcome = "PASS" if mode == "PASS" else "INSUFFICIENT_EVIDENCE"
            result = {k: {"outcome": outcome, "reason": "Deterministic fixture assessment"}
                      for k in ("location", "resolution", "quality")}
        self.reply(200, {"choices": [{"message": {"content": json.dumps(result)}}]})


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--fastapi-port", type=int, required=True)
    parser.add_argument("--provider-port", type=int, required=True)
    args = parser.parse_args()
    base = f"http://127.0.0.1:{args.provider_port}"
    # Override any inherited provider configuration before importing production app.
    os.environ["AI_DUPLICATE_API_URL"] = base + "/duplicates"
    os.environ["AI_DUPLICATE_MODEL"] = "deterministic-test-duplicate"
    os.environ["AI_DUPLICATE_API_KEY"] = ""
    os.environ["AI_VISION_API_URL"] = base + "/vision"
    os.environ["AI_VISION_MODEL"] = "deterministic-test-vision"
    os.environ["AI_VISION_API_KEY"] = ""
    provider = ThreadingHTTPServer(("127.0.0.1", args.provider_port), Provider)
    threading.Thread(target=provider.serve_forever, daemon=True).start()
    from app.main import app
    uvicorn.run(app, host="127.0.0.1", port=args.fastapi_port, access_log=False, log_level="warning")


if __name__ == "__main__":
    main()
