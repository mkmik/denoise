import fcntl, json, os, struct, socket, sys, termios, threading, time
sys.path.insert(0, os.path.dirname(__file__))
from phone import *
HOME = os.path.expanduser("~")
def step(name): print(f"--- {name}", flush=True)
def authorize(key):
    with open(HOME + "/.ssh/authorized_keys", "a") as f: f.write(key + "\n")
def there(what, yes=True):
    if bool(find(what)) != yes: shot("wrong"); print("on screen:", texts()); raise SystemExit(f"{what!r} should {'' if yes else 'not '}be there")
def run(c): return subprocess.run(c, shell=True, capture_output=True, text=True).stdout.strip()
def den(name): return json.loads(run(f"curl -s --unix-socket {HOME}/.local/state/dennet/dennet.sock http://dennet/apis/den.mkm.pub/v1alpha1/namespaces/default/dens/{name}"))["status"]
def size(name): return run(f"stty size < /dev/$(ps -o tty= -p {den(name)['pid']} | tr -d ' ')")
def askers(): return run("pgrep -af 'stty size' | grep -v pgrep").count("ps -o tty=")
def frame(t, p=b""): return struct.pack("<IB", 1 + len(p), t) + p
class Mac:
    """Uses a den as dense does, with 160 columns."""
    def __init__(self, name):
        self.s = socket.socket(socket.AF_UNIX); self.s.connect(den(name)["socket"])
        self.s.sendall(frame(1, struct.pack("<HHB", 160, 45, 1)))
        def read():
            try:
                while self.s.recv(65536): pass
            except OSError: pass
        threading.Thread(target=read, daemon=True).start()
    def type(self, text): self.s.sendall(frame(4, text.encode()))
    def close(self): self.s.sendall(frame(8)); self.s.close()
def write(text):
    sh(f"input text '{text}'"); time.sleep(.5); sh("input keyevent KEYCODE_ENTER"); time.sleep(1.5); check()
def expect(name, cols, seconds=12):
    end = time.time() + seconds
    while time.time() < end:
        now = size(name)
        if (now.split() or ["", ""])[1] == str(cols) if cols else now.split()[1] != "160": print("    size", now, f"after {seconds - (end - time.time()):.1f} s"); return now
        time.sleep(.3)
    shot("wrong"); raise SystemExit(f"the size of {name} is {now}, not {cols}")
NOTE = "in use on another screen"
class Log:
    """Every size that a terminal has, as it changes."""
    def __init__(self, name):
        self.tty = "/dev/" + run(f"ps -o tty= -p {den(name)['pid']}"); self.name = name; self.seen = []; self.on = True
        def look():
            while self.on:
                with open(self.tty) as f: r, c = struct.unpack("HHHH", fcntl.ioctl(f, termios.TIOCGWINSZ, bytes(8)))[:2]
                if not self.seen or self.seen[-1] != (r, c): self.seen.append((r, c))
                time.sleep(.03)
        self.t = threading.Thread(target=look, daemon=True); self.t.start()
    def end(self): self.on = False; self.t.join(); return self.seen
bad = []
def judge(what, log, want):
    seen = log.end(); ok = want(seen); print(f"RESULT {'ok ' if ok else 'BAD'} {log.name}: {what}: {seen}", flush=True)
    if not ok: bad.append(f"{log.name}: {what}"); shot("bad")
same = lambda s: len(s) == 1 and s[0][1] != 160
to_mac = lambda s: len(s) == 2 and s[1] == (45, 160)
def home(): sh("input keyevent KEYCODE_HOME"); time.sleep(.2)
def back_(): sh("am start -n pub.mkm.denoise/.MainActivity"); time.sleep(4); check()
def ime(): return "mInputShown=true" in sh("dumpsys input_method | grep mInputShown")
step("install"); print(adb("uninstall", "pub.mkm.denoise")); print(adb("install", "app.apk", timeout=200)); connect("runner@10.0.2.2:2222", authorize)
W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
def walk(name, tab, other, new):
    step(name); tap(f"^Tab {tab}, "); time.sleep(3); mac = Mac(name); time.sleep(2)
    if name == "sh": mac.type("clear; printf '\\u23fa Running orb stop\\n  \\u23f5\\u23f5 auto mode on\\n\\u2733 \\u2714 \\u26a0 \\u23f8 \\u25b6 \\u2611 \\u2705 \\u2728\\n|\\u23fa|\\u26a0|\\u2714|\\u23f5|\\n\\e[1m\\u23fa bold\\e[0m\\n'\r"); time.sleep(1)
    tap("^Interact$"); expect(name, None); time.sleep(3); shot(f"{name}-phone")
    l = Log(name); home(); time.sleep(8); back_(); judge("another app for 8 s", l, same); there(NOTE, False); shot(f"{name}-back")
    l = Log(name); tap(f"^Tab {other}, "); time.sleep(4); tap(f"^Tab {tab}, "); time.sleep(4); judge("another tab", l, same); there(NOTE, False)
    l = Log(name); sh("input keyevent KEYCODE_SLEEP"); time.sleep(6); unlock(); time.sleep(3); judge("locked", l, same); there(NOTE, False)
    tap("^Keyboard$"); time.sleep(3); print("    keyboard", ime(), size(name))
    l = Log(name); home(); time.sleep(8); back_(); print("    keyboard", ime()); judge("another app, with the keyboard", l, same); shot(f"{name}-keyboard")
    if ime(): tap("^Keyboard$"); time.sleep(3)
    print("    now", size(name))
    l = Log(name); home(); time.sleep(3); mac.type("echo used\r"); time.sleep(3); back_(); time.sleep(3); judge("used on the Mac meanwhile", l, lambda s: len(s) == 3 and s[1] == (45, 160) and s[2] == s[0]); there(NOTE, False); shot(f"{name}-after-mac")
    l = Log(name); home(); time.sleep(70); judge("away for 70 s", l, same if new else to_mac)
    l = Log(name); back_(); time.sleep(2); judge("and back", l, same if new else lambda s: s[-1][1] != 160)
    l = Log(name); sh("am force-stop pub.mkm.denoise"); time.sleep(4); judge("the app is gone", l, same if new else to_mac)
    back_(); time.sleep(4); print("   ", texts()[:8])
    if find("^Home$"): tap("^denoise on my phone$"); time.sleep(3); tap(f"^Tab {tab}, "); time.sleep(3)
    expect(name, None); time.sleep(2)
    l = Log(name); tap("^Interact$"); time.sleep(4); judge("back to Watch", l, to_mac); shot(f"{name}-watch")
    mac.close()
tap("^denoise on my phone$"); time.sleep(4)
walk("sh", 2, 3, False)
walk("agent", 1, 3, True)
step("the default font"); tap("^Tab 2, "); time.sleep(3); mac = Mac("sh"); mac.type("clear; printf '\\u23fa Running orb stop\\n  \\u23f5\\u23f5 auto mode on\\n\\u2733 \\u2714 \\u26a0 \\u23f8 \\u25b6 \\u2611 \\u2705 \\u2728 \\u2714\\ufe0f x\\n'\r"); time.sleep(1); tap("^Interact$"); time.sleep(3); shot("symbols")
tap("^Back$"); time.sleep(1); tap("^Menu$"); tap("Settings"); tap("^Font$"); time.sleep(3); tap("^Inconsolata$"); time.sleep(3); tap("^Done$"); time.sleep(3); shot("symbols-inconsolata")
check(); print("BAD:", bad); print("ALL STEPS DONE")
