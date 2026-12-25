import os, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from phone import *
HOME = os.path.expanduser("~"); KNOWN = HOME + "/.ssh/authorized_keys"; ELSE = HOME + "/elsewhere"
def step(name): print(f"--- {name}", flush=True)
def files():
    for f in (KNOWN, ELSE, HOME + "/other/.ssh/authorized_keys"):
        print("   ", f.replace(HOME, "~"), [l[:22] + "…" + l[-24:] for l in open(f).read().splitlines()] if os.path.exists(f) else None)
def there(what, yes=True):
    if bool(find(what)) != yes: shot("wrong"); print("on screen:", texts()); raise SystemExit(f"{what!r} should {'' if yes else 'not '}be there")
def see(name): shot(name); print("   ", texts())
def after(label, what):
    """Taps the button `what` in the row of `label`, or the first one under it."""
    all_ = nodes(); y = middle(find(label, all_))[1]
    n = min((n for n in all_ if re.search(what, n.get("text", "") + n.get("content-desc", "")) and middle(n)[1] > y - 60), key=lambda n: middle(n)[1])
    x, y = middle(n); sh(f"input tap {x} {y}"); time.sleep(1.5); check()
def logins(): return subprocess.run("pgrep -af 'sshd.*: runner' | grep -v pgrep", shell=True, capture_output=True, text=True).stdout.splitlines()
def authorize(key):
    print("    key:", key[-30:])
    with open(KNOWN, "a") as f: f.write('no-X11-forwarding ' + key + "\n")
    with open(ELSE, "a") as f: f.write(key + "\n")
def start(): sh("am start -n pub.mkm.denoise/.MainActivity"); time.sleep(5); check()
def pin():
    if find("Unlock the SSH key"): sh(f"input text {PIN}"); sh("input keyevent KEYCODE_ENTER"); time.sleep(3); return True

step("install"); print(adb("uninstall", "pub.mkm.denoise")); print(adb("install", "app.apk", timeout=200)); connect("runner@10.0.2.2:2222", authorize)
sh("input keyevent KEYCODE_SLEEP"); unlock(); start()
def state(): 
    all_ = [t for t in texts()]; r = {k: k in all_ for k in ("Parent", "Child", "Closed on the Mac", "Inside")}; print("   ", r, [t for t in all_ if t.startswith(("▾", "▸"))]); return r
def expect(child, inside):
    r = state()
    if (r["Child"], r["Inside"]) != (child, inside): shot("wrong"); raise SystemExit("folds are wrong")
def again(): sh("am force-stop pub.mkm.denoise"); time.sleep(1); start(); wait("^Home$"); time.sleep(3)
def scroll(): sh(f"input swipe {W//2} {int(H*.8)} {W//2} {int(H*.3)} 300"); time.sleep(1.5)
W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
step("as on the Mac"); scroll(); expect(True, False); shot("before")
step("folded"); tap("^Fold Parent$"); tap("^Unfold Closed on the Mac$"); expect(False, True); shot("folded")
step("sideways and back"); sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(4); sh("settings put system user_rotation 0"); time.sleep(4); check(); scroll(); expect(False, True)
step("in a Space and back"); tap("^Parent$"); time.sleep(2); sh("input keyevent KEYCODE_BACK"); time.sleep(2); scroll(); expect(False, True)
step("restart"); again(); scroll(); expect(False, True); shot("restarted")
step("a second connection"); tap("^Menu$"); tap("Settings"); tap("^Add a connection"); x, y = middle(wait("user@host, or")); sh(f"input tap {x} {y}"); time.sleep(1); sh("input text 'runner@10.0.2.2:2223'"); time.sleep(1)
x, y = middle(wait("^Name, if")); sh(f"input tap {x} {y}"); time.sleep(1); sh("input text 'box'"); time.sleep(1); sh("input keyevent KEYCODE_BACK"); time.sleep(1); tap("^Connect$"); time.sleep(3)
if find("Yes, trust this key"): tap("Yes, trust this key")
time.sleep(8); wait("Home"); shot("two")
def heads(): r = [t for t in texts() if t.startswith(("▾", "▸")) and len(t) > 1]; print("   ", r); return r
tap("^▾ 10"); time.sleep(1); shot("machine-folded")
if not any(t.startswith("▸ 10") for t in heads()): raise SystemExit("not folded")
again(); time.sleep(4); shot("machine-restarted")
if not any(t.startswith("▸ 10") for t in heads()) or not any(t.startswith("▾ box") for t in heads()): raise SystemExit("connection's fold is wrong")
tap("^▸ 10"); time.sleep(1); shot("unfolded"); again(); time.sleep(4)
if not any(t.startswith("▾ 10") for t in heads()): raise SystemExit("still folded")
print("ALL STEPS DONE")
