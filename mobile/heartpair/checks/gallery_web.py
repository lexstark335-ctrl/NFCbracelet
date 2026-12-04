"""Render the same entry point in a browser and on the APK's private HTTPS origin."""
from datetime import datetime, timezone
import mimetypes
import os
from pathlib import Path
import shutil
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[3]
GAME = "https://lexstark335-ctrl.github.io/NFS-sunset-nextV2/"

def exercise(browser, bundled, zone):
    context = browser.new_context(
        viewport={"width": 360, "height": 780}, has_touch=True, timezone_id=zone,
        user_agent="Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/140.0.0.0 Mobile Safari/537.36",
    )
    try:
        page = context.new_page()
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        def serve(route):
            path = urlsplit(route.request.url).path
            if not bundled:
                path = path.removeprefix("/NFCbracelet")
            file = ROOT / (path.lstrip("/") or "index.html")
            if file.is_file():
                route.fulfill(path=str(file), content_type=mimetypes.guess_type(file)[0] or "application/octet-stream")
            else:
                route.fulfill(status=404, body="")
        page.route("**/*", serve)
        page.clock.install(time=datetime(2026, 12, 3, 15, 59, 50, tzinfo=timezone.utc))
        page.clock.pause_at(datetime(2026, 12, 3, 15, 59, 59, tzinfo=timezone.utc))
        page.goto("https://appassets.androidplatform.net/index.html" if bundled
                  else "https://lexstark335-ctrl.github.io/NFCbracelet/")
        assert page.locator("img").count() == 5
        assert page.evaluate("Array.from(document.images).every(i => i.complete && i.naturalWidth > 0 && getComputedStyle(i).objectFit === 'contain')")
        assert not page.evaluate("document.documentElement.scrollWidth > innerWidth")
        page.locator("#photo-next").click()
        assert page.locator("#photo-position").inner_text() == "2 / 5"
        page.locator("#date-button").click()
        assert "星期三" in page.locator("#start-date").inner_text()
        assert page.locator("#day-number").inner_text() == "261"
        assert page.locator("#anniversary-status").inner_text() == "还有 105 天"
        page.clock.run_for(1000)
        assert page.locator("#day-number").inner_text() == "262"
        assert page.locator("#anniversary-status").inner_text() == "还有 104 天"
        for stamp, day in [("2026-03-17T16:00:00Z", 1), ("2027-03-17T16:00:00Z", 366)]:
            summary = page.evaluate("s => dateSummary(beijingParts(new Date(s)))", stamp)
            assert summary["daysSinceStart"] + 1 == day
        assert page.locator(".action-primary").get_attribute("href") == GAME
        if bundled:
            assert page.locator("#heartbeat-button").get_attribute("href") == "./heart"
            assert page.locator("#pair-link").is_visible()
            page.evaluate("updateHeartPairStatus('对方应用已收到', true)")
            assert "已收到" in page.locator("#heartbeat-status").inner_text()
        else:
            assert page.locator("#heartbeat-button").get_attribute("href").startswith("intent://lexstark335-ctrl.github.io/NFCbracelet/")
            assert page.locator("#install-link").is_visible()
        assert not errors, errors
        print("PASS", zone, "APK" if bundled else "website", "five photos, subpaths, Beijing midnight, gallery actions")
    finally:
        context.close()

if __name__ == "__main__":
    with sync_playwright() as runtime:
        chrome = os.environ.get("CHROME_BIN") or shutil.which("google-chrome") or shutil.which("chromium")
        browser = runtime.chromium.launch(executable_path=chrome, headless=True, args=["--no-sandbox"])
        try:
            for bundled, tz in [(False, "America/New_York"), (True, "Asia/Shanghai"), (True, "America/Los_Angeles")]:
                exercise(browser, bundled, tz)
        finally:
            browser.close()
