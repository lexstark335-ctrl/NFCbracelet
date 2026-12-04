"""Check anonymous publish and read on an isolated, disposable ntfy topic."""
import json
import secrets
import urllib.request

topic = "https://ntfy.sh/hp1_" + secrets.token_urlsafe(32)
body = secrets.token_urlsafe(18)
post = urllib.request.Request(topic, data=body.encode("ascii"), headers={
    "Content-Type": "text/plain; charset=utf-8",
    "X-Firebase": "no",
    "User-Agent": "HeartPair-Android/1",
})
with urllib.request.urlopen(post, timeout=25) as response:
    sent = json.load(response)
    assert sent["message"] == body and sent["event"] == "message"
with urllib.request.urlopen(topic + "/json?poll=1&since=15m", timeout=25) as response:
    events = [json.loads(line) for line in response if line.strip()]
    assert any(event.get("id") == sent["id"] and event.get("message") == body for event in events)
print("Public relay accepted and returned a disposable test heartbeat.")
