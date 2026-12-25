import json, os, struct, socket, sys, threading, time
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

step("install"); print(adb("uninstall", "pub.mkm.denoise")); print(adb("install", "app.apk", timeout=200)); connect("runner@10.0.2.2:2222", authorize)
# "agent" and "sh" are in the Space "five": one den that tells its size, one that doesn't.
def walk(name, tab, tells):
    step(name); s = den(name); print("    den", s.get("denVersion"))
    tap(f"^Tab {tab}, "); time.sleep(3); mac = Mac(name); time.sleep(3); print("    watching", size(name))
    mac.type("clear; for i in 1 2 3 4 5 6; do printf \"%0.s$i-0123456789 \" 1 2 3 4 5 6 7 8 9; echo; done\r"); time.sleep(4); shot(f"{name}-watch"); print("    askers", askers())
    tap("^Interact$"); phone = expect(name, None); time.sleep(3); there(NOTE, False)
    shot(f"{name}-interact"); time.sleep(4); there(NOTE, False)
    step(f"{name}: the Mac takes it"); mac.type("clear; seq -s ' ' 1 150\r"); expect(name, 160); time.sleep(5); there(NOTE); shot(f"{name}-taken"); print("    askers", askers())
    if size(name).split()[1] != "160": raise SystemExit("the phone fights for it")
    step(f"{name}: a tap"); W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]); sh(f"input tap {W//2} {H//2}"); now = expect(name, None); time.sleep(3); there(NOTE, False); shot(f"{name}-tapped")
    if now != phone: raise SystemExit(f"{now} instead of {phone}")
    step(f"{name}: a key"); tap("^Show keyboard$|^Open the keyboard$|^Keyboard$"); time.sleep(3); mac.type("clear\r"); time.sleep(6); there(NOTE); write("echo-hello"); expect(name, None); time.sleep(2); there(NOTE, False); shot(f"{name}-typed")
    step(f"{name}: watching a change"); sh("input keyevent KEYCODE_BACK"); time.sleep(1); tap("^Watch$|^Interact$|^Stop interacting$"); time.sleep(4); mac.type("clear; stty size\r"); time.sleep(4); shot(f"{name}-again"); print("    size", size(name))
    mac.close()
tap("^denoise on my phone$"); time.sleep(4); print("   ", texts())
walk("sh", 2, False)
walk("agent", 1, True)
step("leaving"); sh("input keyevent KEYCODE_BACK"); time.sleep(5); print("    askers", askers())
if askers(): raise SystemExit("it goes on asking")
check(); print("ALL STEPS DONE")
