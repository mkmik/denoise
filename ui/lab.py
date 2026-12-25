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
def down():
    for _ in range(4): sh(f"input swipe {W//2} {int(H*.8)} {W//2} {int(H*.25)} 200"); time.sleep(.6)
    time.sleep(1)
def see(name): shot(name); t = texts(); print("   ", t[-14:]); return t
step("hosts"); down(); t = see("open")
if not any(x.endswith("attic") and x.startswith("▾") for x in t): raise SystemExit("no attic")
tap("^▾ loop$"); time.sleep(1); tap("^▾ attic$"); time.sleep(1); t = see("folded")
if "Not reached yet" in t or "▸ attic" not in t or "▸ loop" not in t: raise SystemExit("not folded")
step("restart"); again(); down(); t = see("restarted")
if "Not reached yet" in t or "▸ attic" not in t or "▸ loop" not in t: raise SystemExit("forgotten")
tap("^▸ loop$"); time.sleep(1.5); down(); t = see("unfolded")
if "▾ loop" not in t and "Parent" not in t: raise SystemExit("not unfolded")
print("ALL STEPS DONE")
