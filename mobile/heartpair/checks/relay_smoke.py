"""Check anonymous publish and read on an isolated, disposable ntfy topic."""
import json
import secrets
import time
import urllib.request

topic = "https://ntfy.sh/hp1_" + secrets.token_urlsafe(32)
body = secrets.token_urlsafe(18)
post = urllib.request.Request(topic, data=body.encode("ascii"), headers={
    "Content-Type": "text/plain; charset=utf-8",
    "X-Firebase": "no",
    "User-Agent": "HeartPair-Android/1",
})
with urllib.request.urlopen(topic + "/json?since=15m", timeout=30) as stream:
    assert json.loads(stream.readline())["event"] == "open", "stream failed to open"
    with urllib.request.urlopen(post, timeout=20) as response:
        sent = json.load(response)
        assert sent["message"] == body and sent["event"] == "message", "publish was not accepted"
    live = json.loads(stream.readline())
    assert live.get("id") == sent["id"] and live.get("message") == body, "live delivery missing"
print("The production relay delivered a message to a live listener.")

for delay in [1, 2, 3, 5, 8]:
    time.sleep(delay)
    read = urllib.request.Request(topic + "/json?poll=1&since=15m", headers={"Cache-Control": "no-cache"})
    with urllib.request.urlopen(read, timeout=15) as response:
        events = [json.loads(line) for line in response if line.strip()]
    if any(event.get("id") == sent["id"] and event.get("message") == body for event in events):
        print("The saved message was also available after reconnecting.")
        break
else:
    raise RuntimeError("Live delivery succeeded but replay was missing after 19 seconds.")
