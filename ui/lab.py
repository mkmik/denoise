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

step("icon"); print(adb("uninstall", "pub.mkm.denoise")); print(adb("install", "app.apk", timeout=200)); unlock(); sh("input keyevent KEYCODE_HOME"); time.sleep(2)
W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
sh(f"input swipe {W//2} {int(H*.8)} {W//2} {int(H*.2)} 300"); time.sleep(3)
if not find("^denoise$"): sh("input keyevent KEYCODE_ALL_APPS"); time.sleep(3)
print("   ", [t for t in texts()][:20]); shot("apps")
sh("am force-stop pub.mkm.denoise; am start -n pub.mkm.denoise/.MainActivity & sleep 0.6"); shot("splash"); time.sleep(4); check(); shot("started"); print("   ", sh("dumpsys package pub.mkm.denoise | grep versionName").strip())
print("ALL STEPS DONE")
