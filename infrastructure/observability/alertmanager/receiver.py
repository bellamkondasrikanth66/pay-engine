"""Prints the notifications of Alertmanager, one line for each alert. It stores and forwards nothing.

It also shows Prometheus the status of backups, which ./scripts/backup.sh leaves in a file. A program that only runs for
a few seconds cannot be asked itself.
"""
import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

LARGEST = 1_000_000
STATUS = Path("/status/operations.prom")


class Receiver(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/metrics":
            return self.answer(200, STATUS.read_bytes() if STATUS.is_file() else b"")
        self.answer(200)

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        if not 0 < length <= LARGEST:
            return self.answer(400)
        try:
            alerts = json.loads(self.rfile.read(length))["alerts"]
            for alert in alerts:
                labels = alert["labels"]
                since = alert["startsAt"] if alert["status"] == "firing" else alert["endsAt"]
                print(since[:19] + "Z", alert["status"].upper().ljust(8), labels.get("severity", "-").ljust(8),
                      labels.get("alertname", "-"), labels.get("service", ""), "|",
                      alert["annotations"].get("summary", ""))
        except (ValueError, KeyError, TypeError):
            return self.answer(400)
        self.answer(200)

    def answer(self, status, body=b""):
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        """Health checks are of no interest."""


if __name__ == "__main__":
    HTTPServer(("", 9095), Receiver).serve_forever()
