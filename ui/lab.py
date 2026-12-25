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
SHOW = "clear; printf '" + "".join(f"\\{b:03o}" if b > 127 else chr(b) for b in "⏺ Running orb stop\\n  ⏵⏵ auto mode on\\n✳ ✔ ⚠ ⏸ ▶ ☑ ✅ ✨ ✔️ x\\n|⏺|⚠|✔|⏵|\\n\\033[1m⏺ bold\\033[0m\\n".encode()) + "'\r"
def walk(name, tab, new):
    step(name); tap(f"^Tab {tab}, "); time.sleep(3); mac = Mac(name); time.sleep(2); mac.type(SHOW); time.sleep(1)
    tap("^Interact$"); expect(name, None); time.sleep(3); shot(f"{name}-phone")
    def keyboard(want):
        now = ime(); print("    keyboard", now)
        if now != want: bad.append(f"{name}: the keyboard is {now}"); shot("bad"); tap("^Keyboard$"); time.sleep(3)
    tap("^Keyboard$"); time.sleep(3); keyboard(True); print("    ", size(name))
    l = Log(name); home(); time.sleep(8); back_(); keyboard(True); judge("another app, with the keyboard", l, same); shot(f"{name}-keyboard")
    l = Log(name); home(); time.sleep(3); mac.type("echo used\r"); time.sleep(3); back_(); time.sleep(3); judge("used on the Mac meanwhile, with the keyboard", l, lambda s: len(s) == 3 and s[1] == (45, 160) and s[2] == s[0]); there(NOTE, False); shot(f"{name}-after-mac")
    if new: l = Log(name); home(); time.sleep(70); back_(); time.sleep(2); judge("away for 70 s, with the keyboard", l, same); keyboard(True)
    tap("^Keyboard$"); time.sleep(3); keyboard(False); print("    ", size(name))
    l = Log(name); home(); time.sleep(6); back_(); keyboard(False); judge("another app, after closing the keyboard", l, same); shot(f"{name}-closed")
    tap("^Keyboard$"); time.sleep(3); keyboard(True); sh("input keyevent KEYCODE_BACK"); time.sleep(3); keyboard(False)
    l = Log(name); home(); time.sleep(6); back_(); keyboard(False); judge("another app, after closing the keyboard with back", l, same)
    l = Log(name); tap("^Keyboard$"); time.sleep(3); judge("open", l, lambda s: len(s) == 2)
    l = Log(name); tap("^Message$|^Write a message$|message"); time.sleep(3); print("    message", l.end()); shot(f"{name}-message")
    l = Log(name); home(); time.sleep(6); back_(); keyboard(True); print("    message, and back", l.end(), bool(find("Write a message"))); shot(f"{name}-message-back")
    sh("input keyevent KEYCODE_BACK"); time.sleep(1); sh("input keyevent KEYCODE_BACK"); time.sleep(2); print("    ", size(name), texts()[:3])
    l = Log(name); tap("^Interact$"); time.sleep(4); judge("back to Watch", l, to_mac); mac.close()
print("    config", sh("am get-config | head -1").strip())
tap("^denoise on my phone$"); time.sleep(4)
walk("sh", 2, False)
step("the Space's menu, and a real keyboard"); tap("^Tab 1, "); time.sleep(2); tap("^Interact$"); time.sleep(3); tap("^Keyboard$"); time.sleep(3); tap("^Keyboard$"); time.sleep(3)
l = Log("agent"); tap("^Menu$"); time.sleep(2); sh("input keyevent KEYCODE_BACK"); time.sleep(3); print("    keyboard", ime()); sh("input keyevent KEYCODE_E KEYCODE_C KEYCODE_H KEYCODE_O"); time.sleep(2); judge("the menu", l, same); shot("menu"); tap("^Interact$"); time.sleep(2)
walk("agent", 1, True)
step("fonts"); tap("^Interact$"); time.sleep(2); tap("^Back$"); time.sleep(1); tap("^Menu$"); tap("Settings"); tap("^Font$"); time.sleep(3); tap("^Inconsolata$"); time.sleep(3); tap("^Done$"); time.sleep(3); shot("symbols-inconsolata")
check(); print("BAD:", bad); print("ALL STEPS DONE")
