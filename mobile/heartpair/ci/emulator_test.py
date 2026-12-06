#!/usr/bin/env python3
"""Exercise the installed release APK against its actual public relay on two independent AVDs."""
import argparse
import concurrent.futures
import hashlib
import json
import os
import re
import secrets
import subprocess
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.sunset.heartpair"
ACTIVITY = PACKAGE + "/.MainActivity"
PIN = "2468"  # Disposable AVDs only.
CODE = re.compile(r"HP1-[A-Za-z0-9_-]{100,190}")


class CheckFailure(RuntimeError):
    pass


def wait_for(reason, predicate, timeout=40, interval=0.7):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = predicate()
        if value:
            return value
        time.sleep(interval)
    raise CheckFailure(reason)


def relay_probe():
    """Establish runner-side DNS/TLS, publish and replay-read separately from emulator evidence."""
    topic = "hpdiag_" + secrets.token_hex(16)
    root = "https://ntfy.sh/" + topic
    token = "ci-" + secrets.token_hex(12)
    phase = "GET health"
    observed = {"health": False, "published": False, "cached_read": False}
    try:
        with urllib.request.urlopen("https://ntfy.sh/v1/health", timeout=12) as resp:
            if resp.status != 200:
                raise ValueError("HTTP " + str(resp.status))
        observed["health"] = True
        phase = "POST disposable probe"
        req = urllib.request.Request(root, data=token.encode(), headers={"X-Firebase": "no"})
        with urllib.request.urlopen(req, timeout=12) as resp:
            if resp.status // 100 != 2:
                raise ValueError("HTTP " + str(resp.status))
        observed["published"] = True
        phase = "GET cached probe"
        query = urllib.request.Request(root + "/json?poll=1&since=5m", headers={"Cache-Control": "no-cache"})
        for delay in (0, 1, 2, 3, 5):
            time.sleep(delay)
            with urllib.request.urlopen(query, timeout=10) as resp:
                messages = [json.loads(line) for line in resp if line.strip()]
            if any(msg.get("message") == token for msg in messages):
                observed["cached_read"] = True
                return dict(observed, passed=True, details="runner health, HTTPS publish and cached read succeeded")
        return dict(observed, passed=False, details="runner publish succeeded; cache did not return the probe after five polls")
    except urllib.error.HTTPError as exc:
        details = "HTTP {} {}".format(exc.code, exc.read(260).decode(errors="replace").strip())
    except Exception as exc:
        details = type(exc).__name__ + ": " + str(exc)
    return dict(observed, passed=False, details=phase + " — " + details.replace(topic, "[temporary topic]"))


class Phone:
    def __init__(self, serial, evidence):
        self.serial = serial
        self.evidence = evidence
        self.last_labels = []

    def adb(self, *args, timeout=25):
        p = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True, timeout=timeout)
        if p.returncode:
            msg = (p.stderr + p.stdout).decode(errors="replace").strip()[-900:]
            raise CheckFailure(self.serial + " adb: " + CODE.sub("[code]", msg))
        return p.stdout.decode(errors="replace").strip()

    def sh(self, *args, timeout=25):
        return self.adb("shell", *args, timeout=timeout)

    def key(self, name):
        self.sh("input", "keyevent", name)

    def prepare(self, apk):
        self.sh("wm", "size", "840x1600")
        self.sh("wm", "density", "270")
        for name in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            self.sh("settings", "put", "global", name, "0")
        self.sh("svc", "power", "stayon", "true")
        self.sh("settings", "put", "system", "screen_off_timeout", "1800000")
        self.sh("settings", "put", "secure", "lock_screen_lock_after_timeout", "0")
        self.sh("settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
        self.key("KEYCODE_WAKEUP")
        self.sh("wm", "dismiss-keyguard")
        installed = self.adb("install", "--no-streaming", "-r", str(apk), timeout=100)
        if "Success" not in installed:
            raise CheckFailure(self.serial + " APK install returned " + installed)
        self.open()

    def open(self):
        self.sh("am", "start", "-W", "-n", ACTIVITY)

    def ui(self):
        output = self.sh("rm -f /data/local/tmp/heartpair-ui.xml; "
                         "uiautomator dump --compressed /data/local/tmp/heartpair-ui.xml >/dev/null; "
                         "cat /data/local/tmp/heartpair-ui.xml 2>/dev/null || true", timeout=23)
        try:
            nodes = list(ET.fromstring(output).iter("node"))
        except ET.ParseError:
            return []
        self.last_labels = [CODE.sub("[code]", n.get("text") or n.get("content-desc") or "")
                            for n in nodes if n.get("text") or n.get("content-desc")]
        return nodes

    @staticmethod
    def bounds(node):
        match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if match:
            x1, y1, x2, y2 = map(int, match.groups())
            if x2 > x1 and y2 > y1:
                return (x1 + x2) // 2, (y1 + y2) // 2
        return None

    def find(self, ident=None, text=None):
        for n in self.ui():
            if ident and not n.get("resource-id", "").endswith("/" + ident):
                continue
            if text and text not in n.get("text", ""):
                continue
            if self.bounds(n):
                return n
        return None

    def tap(self, ident=None, text=None, timeout=24):
        def target():
            node = self.find(ident=ident, text=text)
            return self.bounds(node) if node is not None else None
        x, y = wait_for(self.serial + " missing UI " + str(ident or text), target, timeout)
        self.sh("input", "tap", str(x), str(y))

    def text(self, ident):
        node = self.find(ident=ident)
        return node.get("text", "") if node is not None else ""

    def web_item(self, text, click=False, exact=False):
        """Use the release WebView's accessibility nodes, including links below the fold."""
        for forward in [True, True, True, False, False, False, False]:
            for node in self.ui():
                labels = [node.get("text", "").strip(), node.get("content-desc", "").strip()]
                bounds = self.bounds(node)
                matches = (any(label in (text, text + " 💓") for label in labels) if exact
                           else any(text in label for label in labels))
                if matches and bounds and 20 < bounds[1] < 1565:
                    if click:
                        self.sh("input", "tap", str(bounds[0]), str(bounds[1]))
                    return bounds
            start, end = ("1250", "590") if forward else ("520", "1210")
            self.sh("input", "swipe", "417", start, "417", end, "275")
        raise CheckFailure(self.serial + " cannot find album item " + text + " — " + " | ".join(self.last_labels))

    def settings(self):
        if self.find(ident="screen") is None and self.find(ident="copy") is None:
            self.web_item("配对与接收", click=True)
            wait_for("pairing settings failed to open", lambda: self.find(ident="copy") is not None)

    def album(self):
        if self.find(ident="back_home") is not None:
            self.tap("back_home")
        elif self.find(ident="screen") is not None:
            self.web_item("返回相册", click=True, exact=True)

    def capture_album(self, name):
        png = subprocess.check_output(["adb", "-s", self.serial, "exec-out", "screencap", "-p"], timeout=20)
        (self.evidence / (name + ".png")).write_bytes(png)

    def album_checks(self):
        self.sh("svc", "wifi", "disable")
        self.sh("svc", "data", "disable")
        try:
            # Rerender from a cold start with external connectivity disabled.
            self.sh("am", "force-stop", PACKAGE)
            self.open()
            self.web_item("我们的合照")
            self.capture_album("offline-castle")
            self.web_item("下一张", click=True)
            self.web_item("2 / 5")
            self.capture_album("offline-autumn")
            self.web_item("上一张", click=True)
            self.web_item("1 / 5")
            self.web_item("查看日期", click=True)
            self.web_item("2026年3月18日")
            self.web_item("星期三")
            self.web_item("收起日期", click=True)
        finally:
            self.sh("svc", "wifi", "enable")
            self.sh("svc", "data", "enable")

    def check_update_button(self):
        self.settings()
        self.web_item("检查更新", click=True, exact=True)

    def update_fixture(self, fixture):
        self.prepare(fixture)
        try:
            wait_for("foreground did not discover a newer public version",
                     lambda: self.find(ident="update_banner") is not None, timeout=35)
            banner = self.text("update_banner")
            version = re.fullmatch(r"发现新版本 ([0-9.]+) · 查看更新", banner)
            assert version, banner
            self.tap("update_banner")
            self.web_item("当前版本 0.1")
            self.web_item("下载更新")
            message = self.text("message")
            assert "当前版本 0.1" in message and message.replace("当前版本 0.1", "").strip(), message
            self.capture_album("in-app-update-offer")
            self.tap(text="稍后")
            self.sh("svc", "wifi", "disable")
            self.sh("svc", "data", "disable")
            try:
                self.sh("am", "force-stop", PACKAGE)
                self.open()
                assert self.text("update_banner") == banner
                self.check_update_button()
                wait_for("offline manual check did not explain the network error",
                         lambda: self.find(text="暂时无法检查更新") is not None, timeout=25)
                self.tap(text="关闭")
            finally:
                self.sh("svc", "wifi", "enable")
                self.sh("svc", "data", "enable")
            self.key("KEYCODE_BACK")
            self.web_item("我们的合照")
            self.tap("update_banner")
            self.tap(text="下载更新")
            # Android logs the result of resolving the browser intent even on a browserless AOSP image.
            log = self.adb("logcat", "-d", "-s", "ActivityTaskManager:I")
            assert "android.intent.action.VIEW" in log and "github.com" in log, "No external GitHub VIEW intent"
            return version.group(1)
        finally:
            self.adb("uninstall", PACKAGE)

    def installed_update_check(self):
        self.check_update_button()
        wait_for("manual check did not show the installed release status",
                 lambda: any(x in self.last_labels for x in ("已是最新版本", "当前版本已领先"))
                 if self.ui() else False, timeout=30)
        self.capture_album("in-app-version-status")
        self.tap(text="知道了")
        self.key("KEYCODE_BACK")

    def bracelet_links(self):
        url = "https://lexstark335-ctrl.github.io/NFCbracelet/"
        for action in ("android.intent.action.VIEW", "android.nfc.action.NDEF_DISCOVERED"):
            self.settings()
            launch = self.sh("am", "start", "-W", "-a", action, "-d", url, "-p", PACKAGE)
            if "Error" in launch or "unable to resolve" in launch:
                raise CheckFailure("bracelet dispatch failed for " + action)
            self.web_item("我们的合照")
        self.settings()
        launch = self.sh("am", "start", "-W", "-a", "android.intent.action.VIEW",
                         "-c", "android.intent.category.BROWSABLE", "-d", "heartpair://album/open")
        if PACKAGE not in launch:
            raise CheckFailure("private album link did not open HeartPair: " + launch)
        self.web_item("我们的合照")
        for sibling in ("heartpair://album/send", "heartpair://other/open",
                        "https://lexstark335-ctrl.github.io/NFS-sunset-nextV2/",
                        url + "downloads/HeartPair.apk"):
            matches = self.sh("cmd", "package", "query-activities", "--brief", "-a",
                              "android.intent.action.VIEW", "-d", sibling, "-p", PACKAGE)
            if PACKAGE + "/" in matches:
                raise CheckFailure("album claimed an unrelated URL: " + sibling)

    def verify_live_domain(self):
        host = "lexstark335-ctrl.github.io"
        with urllib.request.urlopen("https://" + host + "/.well-known/assetlinks.json", timeout=20) as response:
            published = json.load(response)
            assert response.status == 200 and response.headers.get_content_type() == "application/json"
            assert response.geturl() == "https://" + host + "/.well-known/assetlinks.json"
        expected = json.loads((Path(__file__).resolve().parents[1] / "app-links/assetlinks.json").read_text())[0]
        assert expected in published
        self.sh("pm", "verify-app-links", "--re-verify", PACKAGE)
        def verified():
            state = self.sh("pm", "get-app-links", PACKAGE)
            (self.evidence / "app-links-state.txt").write_text(state)
            return re.search(r"(?m)^\s*" + re.escape(host) + r": verified\s*$", state)
        wait_for("Android did not verify the live association", verified, timeout=150, interval=3)
        url = "https://" + host + "/NFCbracelet/"
        result = self.sh("am", "start", "-W", "-a", "android.intent.action.VIEW",
                         "-c", "android.intent.category.BROWSABLE", "-d", url)
        assert PACKAGE in result, "Android did not open the album by default: " + result
        self.web_item("我们的合照")

    def checkpoint(self, name):
        labels = self.last_labels
        (self.evidence / (self.serial + "-" + name + ".json")).write_text(
            json.dumps(labels, ensure_ascii=False, indent=2), encoding="utf8")

    def own_code(self):
        self.settings()
        self.tap("copy")
        self.tap("peer")
        self.key("KEYCODE_PASTE")
        def read_code():
            candidate = self.text("peer")
            return candidate if CODE.fullmatch(candidate) else ""
        code = read_code()
        if not code:
            self.sh("input", "keycombination", "KEYCODE_CTRL_LEFT", "KEYCODE_V")
            code = wait_for(self.serial + " copy/paste of public pairing code failed", read_code, 20)
        # Reopen the setup form with its local identity intact and a fresh empty text field.
        self.sh("am", "force-stop", PACKAGE)
        self.open()
        return code

    def bind(self, code):
        self.settings()
        self.tap("peer")
        self.sh("input", "text", code)
        self.tap("connect")
        self.tap(text="同意配对")
        wait_for(self.serial + " did not pair", lambda: self.text("pair_note").startswith("已在本机配对"))
        self.checkpoint("paired")

    def notification(self, ident):
        keys = self.sh("cmd", "notification", "list").splitlines()
        needle = "|" + PACKAGE + "|" + str(ident) + "|"
        return next((line.strip() for line in keys if needle in line), "")

    def enable(self, first=False):
        self.settings()
        self.tap("listen", text="开启接收")
        if first:
            self.tap("permission_allow_button")
        wait_for(self.serial + " foreground notification missing", lambda: self.notification(1))
        wait_for(self.serial + " listen switch did not change", lambda: self.text("listen") == "暂停接收")
        self.checkpoint("receive-enabled")

    def connected(self):
        self.settings()
        def up():
            label = self.text("receive_state")
            return "已连接" in label
        try:
            wait_for(self.serial + " has no confirmed connection to the APK's public ntfy.sh stream", up, 65)
        except CheckFailure as failure:
            raise CheckFailure(str(failure) + " — UI " + " | ".join(self.last_labels)) from failure

    def pause(self):
        self.settings()
        self.tap("listen", text="暂停接收")
        wait_for(self.serial + " failed to remove the foreground notification", lambda: not self.notification(1))
        wait_for(self.serial + " failed to show paused state", lambda: "已暂停" in self.text("receive_state"))

    def is_locked(self):
        policy = self.sh("dumpsys", "window", "policy")
        keyguard = policy.partition("KeyguardServiceDelegate")[2]
        if re.search(r"(?m)^\s*showing=true\b", keyguard):
            return True
        trust = self.sh("dumpsys", "trust")
        return bool(re.search(r"\bdeviceLocked=(?:1|true)\b", trust))

    def asleep(self):
        power = self.sh("dumpsys", "power")
        return bool(re.search(r"mWakefulness(?:Raw)?=(?:Asleep|Dozing)|Display Power: state=OFF", power))

    def lock_in_background(self):
        # Only introduce a secure lock once pairing has finished. Some Android
        # builds immediately lock after the new credential has been committed.
        self.sh("locksettings", "set-pin", PIN)
        self.sh("svc", "power", "stayon", "false")
        self.key("KEYCODE_HOME")
        def home_active():
            activities = self.sh("dumpsys", "activity", "activities")
            lines = [line for line in activities.splitlines()
                     if re.search(r"\b(?:topResumedActivity|mResumedActivity)[:=]", line)]
            return bool(lines) and all(PACKAGE not in line for line in lines)
        wait_for(self.serial + " activity failed to move to background", home_active)
        self.key("KEYCODE_SLEEP")
        wait_for(self.serial + " screen failed to turn off", self.asleep)
        wait_for(self.serial + " keyguard failed to lock", self.is_locked)
        if not self.notification(1):
            raise CheckFailure(self.serial + " receiver service notification disappeared after HOME + lock")

    def motor_events(self):
        history = self.sh("dumpsys", "vibrator_manager")
        return {line.strip() for line in history.splitlines()
                if PACKAGE in line and "usage: NOTIFICATION" in line
                and re.search(r"\|\s*effect\s*\|\s*finished\s*\|", line)}

    def expect_motor(self, before, direct):
        # API 35 records the origin, usage and played steps of a completed vibration.
        origin = PACKAGE + " (uid=" if direct else "Notification (" + PACKAGE
        pulse = "Step=400ms" if direct else "Step=240ms"
        wait_for("OS vibrator history lacks " + origin + " " + pulse, lambda: any(
            origin in event and pulse in event for event in self.motor_events() - before), timeout=15)
        time.sleep(0.7)
        events = self.motor_events() - before
        assert len(events) == 1, "Expected one notification vibration: " + str(events)
        print("PASS OS vibrator service:", next(iter(events)), flush=True)

    def enable_compatibility(self):
        self.settings()
        self.web_item("兼容振动（仅振动）", click=True, exact=True)
        mode = self.find(ident="compat_vibration")
        assert mode is not None and mode.get("checked") == "true"
        before = self.motor_events()
        self.web_item("测试本机振动", click=True, exact=True)
        self.expect_motor(before, direct=True)
        self.web_item("返回相册", click=True, exact=True)

    def vibration_evidence(self):
        # Android versions differ in how much virtual vibrator history the HAL exposes.
        # Store OS diagnostics independently of receipt/ack assertions.
        for service in ("vibrator_manager", "notification"):
            output = self.sh("dumpsys", service)
            selected = [line for line in output.splitlines() if
                        PACKAGE in line or (service == "vibrator_manager" and
                        any(word in line.lower() for word in ("vibrat", "notification", "duration", "status")))]
            (self.evidence / (self.serial + "-" + service + ".log")).write_text(
                "\n".join(selected)[-120000:] + "\n", encoding="utf8")

    def unlock(self):
        self.key("KEYCODE_WAKEUP")
        self.sh("wm", "dismiss-keyguard")
        if self.is_locked():
            time.sleep(1)
            self.sh("input", "swipe", "420", "1370", "420", "350", "280")
            time.sleep(0.5)
            self.sh("input", "text", PIN)
            self.key("KEYCODE_ENTER")
        wait_for(self.serial + " failed to unlock local test PIN", lambda: not self.is_locked())
        self.open()

    def send(self, accepted=True, from_pairing=False):
        if from_pairing:
            self.settings()
            xy = self.web_item("心动 💓", exact=True)
        else:
            self.album()
            xy = self.web_item("心动", exact=True)
        expectation = "accepted" if accepted else "rejected"
        # uiautomator dump waits for an idle screen and can miss a 3 s transient.
        # A separate self-targeting test APK samples accessibility during the actual tap.
        result = self.sh("am", "instrument", "-w", "-r", "-e", "x", str(xy[0]),
                         "-e", "y", str(xy[1]), "-e", "expect", expectation,
                         "io.sunset.heartprobe/.EffectProbe", timeout=25)
        match = re.search(r"heart_probe=(accepted/(?:心跳涟漪|双心相遇|粉色情书)|rejected/no effect)", result)
        if not match or not match[1].startswith(expectation + "/"):
            raise CheckFailure("Unexpected sender animation: " + result)
        print("PASS sender UI:", self.serial, match[1], flush=True)

    def ack(self):
        self.settings()
        wait_for(self.serial + " sender UI never received a signed acknowledgement",
                 lambda: "对方应用已收到" in self.text("status"), 65)
        self.checkpoint("ack")

    def assert_no_heart(self, seconds):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            if self.notification(2):
                raise CheckFailure(self.serial + " displayed a heartbeat while paused or replayed one on resume")
            time.sleep(0.8)


def parallel(*jobs):
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(jobs)) as pool:
        pending = [pool.submit(job) for job in jobs]
        return [future.result() for future in pending]


def perform(args):
    args.evidence.mkdir(parents=True, exist_ok=True)
    report = {"apk_sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest(),
              "environment": "two Android virtual devices, release APK, public ntfy.sh", "checks": []}
    def record(name):
        report["checks"].append(name)
        print("PASS", name, flush=True)
    a = Phone("emulator-5554", args.evidence)
    b = Phone("emulator-5556", args.evidence)
    try:
        report["host_public_relay"] = relay_probe()
        print("Runner relay probe:", report["host_public_relay"], flush=True)
        offered = a.update_fixture(args.update_fixture)
        record("older version automatically offered real release " + offered + " with notes, download, dismiss and offline recovery")
        parallel(lambda: a.prepare(args.apk), lambda: b.prepare(args.previous_apk))
        a.installed_update_check()
        record("manual check on the signed APK reported its version without offering a downgrade")
        a.album_checks()
        record("fresh offline gallery showed the original photo, gallery controls and Beijing dates")
        a.bracelet_links()
        record("HTTPS VIEW, legacy NFC and browsable heartpair://album/open opened the gallery; unrelated URLs were excluded")
        if os.environ.get("HEARTPAIR_VERIFY_DOMAIN") == "1":
            a.verify_live_domain()
            record("Android verified the public domain and opened the original HTTPS URL with no package specified")
        a.send(accepted=False)
        record("unpaired tap opened pairing without an animated send")
        a_code, b_code = parallel(a.own_code, b.own_code)
        if a_code == b_code:
            raise CheckFailure("two installations produced the same public code")
        parallel(lambda: a.bind(b_code), lambda: b.bind(a_code))
        record("two distinct public codes exchanged and explicit pairing confirmed in both UIs")
        parallel(lambda: a.enable(True), lambda: b.enable(True))
        record("both users granted the notification permission and enabled a visible foreground receiver")
        upgraded = b.adb("install", "--no-streaming", "-r", str(args.apk), timeout=100)
        if "Success" not in upgraded:
            raise CheckFailure("upgrade failed: " + upgraded)
        b.open()
        b.settings()
        if not b.text("pair_note").startswith("已在本机配对"):
            raise CheckFailure("upgrading 1.4 lost the stored pairing")
        if b.text("listen") == "开启接收":
            b.enable()
        record("1.4 upgraded in place and retained the existing partner and notification permission")
        try:
            parallel(a.connected, b.connected)
            record("both APKs connected to their public relay subscriptions")
        except CheckFailure as exc:
            report["subscription_observation"] = str(exc)
            print("Public subscription check:", exc, "— attempting actual locked-device send", flush=True)
        if a.notification(2) or b.notification(2):
            raise CheckFailure("unexpected pre-existing heartbeat notification")
        b.enable_compatibility()
        record("receiver compatibility self-test requested one system notification-usage pulse")
        b.lock_in_background()
        b_before = b.motor_events()
        a.send()
        try:
            wait_for("B did not post a heartbeat notification while locked", lambda: b.notification(2), 65)
        except CheckFailure as exc:
            raise CheckFailure(str(exc) + " — sender UI: " + a.text("status")) from exc
        b.expect_motor(b_before, direct=True)
        b.vibration_evidence()
        if not b.is_locked():
            raise CheckFailure("B keyguard was unlocked before receipt")
        a.ack()
        record("A to B: HOME then screen-off/PIN-locked B posted heartbeat notification; A received app acknowledgement")
        b.unlock()
        a.pause()
        b.send(from_pairing=True)
        b.settings()
        wait_for("paused test requires a relay-accepted send", lambda: "已提交" in b.text("status"))
        a.assert_no_heart(5)
        if "对方应用已收到" in b.text("status"):
            raise CheckFailure("paused A unexpectedly acknowledged B")
        a.enable()
        a.connected()
        a.assert_no_heart(5)
        if "对方应用已收到" in b.text("status"):
            raise CheckFailure("resumed A acknowledged a message sent during pause")
        record("paused A neither notified nor acknowledged, including after explicitly resuming")
        a.lock_in_background()
        a_before = a.motor_events()
        b.send()
        wait_for("A did not post a heartbeat notification while locked", lambda: a.notification(2), 65)
        a.expect_motor(a_before, direct=False)
        a.vibration_evidence()
        if not a.is_locked():
            raise CheckFailure("A keyguard was unlocked before receipt")
        b.ack()
        record("B to A: HOME then screen-off/PIN-locked A posted heartbeat notification; B received app acknowledgement")
        report["passed"] = True
    except Exception as exc:
        report["passed"] = False
        report["failure"] = CODE.sub("[code]", str(exc))
        print("FAIL", report["failure"], flush=True)
        for phone in (a, b):
            phone.checkpoint("last-ui")
            print(phone.serial, "last screen:", " | ".join(phone.last_labels)[:550], flush=True)
        raise
    finally:
        (args.evidence / "result.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                                                 encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--update-fixture", type=Path, required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--previous-apk", type=Path, required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    perform(parser.parse_args())
