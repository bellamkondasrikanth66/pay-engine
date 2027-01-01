"""Prints the notifications of Alertmanager, one line for each alert. It stores and forwards nothing."""
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

LARGEST = 1_000_000


class Receiver(BaseHTTPRequestHandler):
    def do_GET(self):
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

    def answer(self, status):
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, *args):
        """Health checks are of no interest."""


if __name__ == "__main__":
    HTTPServer(("", 9095), Receiver).serve_forever()
