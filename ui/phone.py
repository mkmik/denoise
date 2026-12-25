"""Drives denoise on an emulator, over adb: finds things by their text, taps them, takes pictures."""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

OUT = os.environ.get("OUT", "shots")
PIN = "1234"
os.makedirs(OUT, exist_ok=True)
count = 0


def adb(*args, timeout=60):
    return subprocess.run(["adb", *args], capture_output=True, timeout=timeout, text=True).stdout


def sh(command, timeout=60):
    return adb("shell", command, timeout=timeout)


def shot(name):
    global count
    count += 1
    path = f"{OUT}/{count:02}-{name}.png"
    with open(path, "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
    print(f"[{time.strftime('%H:%M:%S')}] picture {path}", flush=True)


def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        xml = sh("cat /sdcard/ui.xml")
        if "<hierarchy" in xml:
            return [n.attrib for n in ET.fromstring(xml[xml.index("<?xml"):] if "<?xml" in xml else xml).iter("node")]
        time.sleep(1)
    return []


def texts():
    return [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")]


def find(what, all_=None):
    for n in all_ if all_ is not None else nodes():
        if re.search(what, n.get("text", "")) or re.search(what, n.get("content-desc", "")):
            return n
    return None


def middle(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
    return (x1 + x2) // 2, (y1 + y2) // 2


def wait(what, seconds=40):
    end = time.time() + seconds
    while time.time() < end:
        check()
        n = find(what)
        if n:
            return n
        time.sleep(1)
    shot("missing")
    print("on screen:", texts())
    raise SystemExit(f"never saw {what!r}")


def tap(what, seconds=40):
    x, y = middle(wait(what, seconds))
    print(f"[{time.strftime('%H:%M:%S')}] tap {what!r} at {x},{y}", flush=True)
    sh(f"input tap {x} {y}")
    time.sleep(1.5)
    check()


def crash():
    return adb("logcat", "-d", "-b", "crash", timeout=60)


def check():
    log = crash()
    if "pub.mkm.denoise" in log:
        shot("crash")
        print("=== CRASH ===\n" + log[:7000], flush=True)
        raise SystemExit("denoise crashed")


def unlock():
    sh("input keyevent KEYCODE_SLEEP"); time.sleep(2)
    for _ in range(8):
        sh("input keyevent KEYCODE_WAKEUP"); time.sleep(2)
        sh("wm dismiss-keyguard"); time.sleep(3)
        if find("PIN area"):
            sh(f"input text {PIN}"); time.sleep(1); sh("input keyevent KEYCODE_ENTER"); time.sleep(4)
        if "showing=false" in sh("dumpsys window policy | grep -m1 -iE 'showing='").lower() and not find("PIN area"):
            return
    print(sh("dumpsys window policy | grep -i -A3 keyguard")[:600])


def connect(address, authorize):
    """From a fresh install to the list of Spaces."""
    sh(f"locksettings set-pin {PIN}")
    unlock()
    for p in ("POST_NOTIFICATIONS", "ACCESS_LOCAL_NETWORK"):
        print(sh(f"pm grant pub.mkm.denoise android.permission.{p} 2>&1"))
    sh("am start -n pub.mkm.denoise/.MainActivity"); time.sleep(4)
    shot("start")
    key = wait("^ecdsa-sha2")["text"]
    authorize(key)
    x, y = middle(wait("user@host, or"))
    sh(f"input tap {x} {y}"); time.sleep(1)
    sh(f"input text '{address}'"); time.sleep(1)
    sh("input keyevent KEYCODE_BACK"); time.sleep(1)
    tap("^Connect$")
    # The dialogs come in the order in which they are needed.
    for _ in range(40):
        check()
        now = nodes()
        if find("Yes, trust this key", now):
            shot("trust"); tap("Yes, trust this key")
        elif find("Unlock the SSH key", now) or find("(?i)enter your pin|screen lock", now):
            shot("pin"); sh(f"input text {PIN}"); sh("input keyevent KEYCODE_ENTER"); time.sleep(2)
        elif find("^Home$", now):
            return
        time.sleep(1)
    shot("not-connected")
    print(texts())
    raise SystemExit("did not connect")
