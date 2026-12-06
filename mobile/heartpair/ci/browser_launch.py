"""Tap the deployed bracelet site, or this checkout at its exact HTTPS origin, in Android Chrome."""
import mimetypes
import os
import re
import subprocess
import time
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import unquote, urlsplit

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[3]
TEMP = Path(os.environ["RUNNER_TEMP"])
SITE = "https://lexstark335-ctrl.github.io/NFCbracelet/"
CHROME = "com.android.chrome"
APP = "io.sunset.heartpair"
LIVE = os.environ.get("HEARTPAIR_LIVE_SITE") == "1"


def adb(*args, check=True):
    result = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=60, check=check)
    return result.stdout.strip()


def nodes():
    text = adb("shell", "uiautomator dump /data/local/tmp/browser-ui.xml >/dev/null && cat /data/local/tmp/browser-ui.xml", check=False)
    try:
        return list(ET.fromstring(text[text.index("<?xml"):]).iter("node"))
    except (ValueError, ET.ParseError):
        return []


def confirm(labels, visible=None):
    for node in (nodes() if visible is None else visible):
        if node.get("package") not in (CHROME, "android", "com.google.android.permissioncontroller", "com.android.intentresolver"):
            continue
        if (node.get("text") or node.get("content-desc") or "").strip().casefold() not in labels:
            continue
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if bounds:
            left, top, right, bottom = map(int, bounds.groups())
            adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))
            return


def chrome():
    if not adb("shell", "pm", "path", CHROME).startswith("package:"):
        raise RuntimeError("Chrome missing from the Google Play system image")
    version = adb("shell", "dumpsys", "package", CHROME)
    print("Android Chrome", re.search(r"versionName=(\S+)", version).group(1))
    adb("shell", "settings", "put", "global", "device_provisioned", "1")
    adb("shell", "settings", "put", "secure", "user_setup_complete", "1")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "am", "set-debug-app", "--persistent", CHROME)
    adb("shell", "echo 'chrome --no-first-run --disable-fre --no-default-browser-check' > /data/local/tmp/chrome-command-line")
    adb("shell", "am", "force-stop", CHROME)
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", SITE, "-p", CHROME)
    adb("forward", "tcp:9222", "localabstract:chrome_devtools_remote")
    deadline = time.monotonic() + 75
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen("http://127.0.0.1:9222/json/list", timeout=2) as result:
                if '"page"' in result.read().decode():
                    return
        except OSError:
            pass
        confirm({"use without an account", "accept & continue", "no thanks", "continue without an account", "don't allow"})
        time.sleep(1)
    raise RuntimeError("No Chrome page found after first launch")


def serve_checkout(route):
    path = unquote(urlsplit(route.request.url).path).removeprefix("/NFCbracelet/")
    if path.endswith("/") or not path:
        path += "index.html"
    file = (ROOT / path).resolve()
    if file.is_relative_to(ROOT) and file.is_file():
        route.fulfill(path=str(file), content_type=mimetypes.guess_type(file.name)[0] or "application/octet-stream")
    else:
        route.fulfill(status=404, body="Missing test asset")


def tap(page, session, selector):
    target = page.locator(selector)
    target.scroll_into_view_if_needed()
    rect = target.bounding_box()
    assert rect, selector
    point = {"x": rect["x"] + rect["width"] / 2, "y": rect["y"] + rect["height"] / 2}
    session.send("Input.dispatchTouchEvent", {"type": "touchStart", "touchPoints": [point]})
    session.send("Input.dispatchTouchEvent", {"type": "touchEnd", "touchPoints": []})


def album(timeout=50):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        window = adb("shell", "dumpsys", "activity", "activities")
        visible = nodes()
        # A slow Google Play emulator can put this unrelated OS dialog on top of the
        # already-resumed album. Close only that specific launcher error.
        if any(n.get("package") == "android" and "pixel launcher" in n.get("text", "").lower()
               and "responding" in n.get("text", "").lower() for n in visible):
            print("Emulator: dismissing stalled Pixel Launcher")
            confirm({"close app"}, visible)
            continue
        if re.search(r"(?:mResumedActivity|topResumedActivity)[^\n]*io\.sunset\.heartpair/", window):
            if any(n.get("resource-id") == APP + ":id/gallery" or
                   (n.get("package") == APP and n.get("class") == "android.webkit.WebView") for n in visible):
                return
        else:
            confirm({"open", "just once", "continue", "allow"}, visible)
        time.sleep(0.5)
    raise RuntimeError("A browser tap did not bring the native album to the foreground")


def install(path):
    assert "Success" in adb("install", "--no-streaming", str(path))


def exercise():
    chrome()
    with sync_playwright() as playwright:
        browser = playwright.chromium.connect_over_cdp("http://127.0.0.1:9222")
        context = browser.contexts[0]
        if not LIVE:
            context.route(SITE + "**", serve_checkout)
        page = context.pages[0]
        session = context.new_cdp_session(page)
        print("Testing", "live Pages" if LIVE else "checkout rendered at the public HTTPS origin")

        def home():
            # Bring the existing browser back without sending an Android URL intent to HeartPair.
            adb("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", CHROME)
            page.bring_to_front()
            page.goto(SITE, wait_until="domcontentloaded")
            page.wait_for_selector("#heartbeat-button")
            assert "Android" in page.evaluate("navigator.userAgent")

        def fallback():
            tap(page, session, "#heartbeat-button")
            page.wait_for_url(SITE + "open-app/", timeout=16000, wait_until="domcontentloaded")
            assert page.locator("#install-link").is_visible()

        home()
        fallback()
        print("PASS no app installed: tapping the main button opened help with a separate APK download")
        install(TEMP / "previous.apk")
        home()
        fallback()
        tap(page, session, "#legacy-app-link")
        album()
        print("PASS released 1.4: the primary falls back to help and the compatible button opens the native album")

        assert "Success" in adb("uninstall", APP)
        install(TEMP / "current.apk")
        home()
        tap(page, session, "#heartbeat-button")
        album()
        print("PASS installed current APK: primary button opens the native album on the unpaired device")
        home()
        tap(page, session, "#open-app-help")
        page.wait_for_url(SITE + "open-app/", wait_until="domcontentloaded")
        tap(page, session, "#direct-app-link")
        album()
        print("PASS manual direct link opens the same native album")
        # The original link is browser-dependent; its outcome on this image is diagnostic.
        assert "Success" in adb("uninstall", APP)
        install(TEMP / "previous.apk")
        old_web = TEMP / "previous-web"
        context.route(SITE, lambda r: r.fulfill(path=str(old_web / "index.html"), content_type="text/html"))
        context.route(SITE + "app.js*", lambda r: r.fulfill(path=str(old_web / "app.js"), content_type="application/javascript"))
        home()
        previous_href = page.locator("#heartbeat-button").get_attribute("href")
        assert "scheme=https;" in previous_href and "HeartPair.apk" in previous_href
        tap(page, session, "#heartbeat-button")
        try:
            album(timeout=12)
        except RuntimeError:
            print("OBS original published button with 1.4: native album did not appear in this Chrome run")
        else:
            print("OBS original published button with 1.4: native album opened in this Chrome run")


if __name__ == "__main__":
    try:
        exercise()
    except Exception:
        evidence = TEMP / "browser-evidence"
        evidence.mkdir(exist_ok=True)
        with (evidence / "screen.png").open("wb") as screenshot:
            subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=screenshot, timeout=15)
        if nodes():
            (evidence / "ui.xml").write_text(adb("shell", "cat /data/local/tmp/browser-ui.xml"), encoding="utf8")
        (evidence / "focus.txt").write_text(adb("shell", "dumpsys", "activity", "activities"), encoding="utf8")
        raise
