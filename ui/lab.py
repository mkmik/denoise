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

step("a new installation"); print(adb("uninstall", "pub.mkm.denoise")); print(adb("install", "app.apk", timeout=200))
connect("runner@10.0.2.2:2222", authorize); there("Unlock the SSH key", False); see("connected"); print("    pictures so far:", os.listdir("shots"))
step("start again, long after the unlock"); sh("am force-stop pub.mkm.denoise"); time.sleep(70); start(); time.sleep(5); there("Unlock the SSH key", False); there("^Home$"); shot("again")
step("reconnect while the phone is locked"); sh("input keyevent KEYCODE_SLEEP"); time.sleep(70)
pids = lambda: sorted(int(l.split()[0]) for l in logins())
print("    showing:", sh("dumpsys window policy | grep -m1 -iE 'showing='").strip()); before = pids(); print("    before", before)
for p in before: subprocess.run(["sudo", "kill", "-9", str(p)])
time.sleep(1); print("    cut", pids())
for i in range(40):
    time.sleep(3); now = pids()
    if now and not set(now) & set(before): break
print("    new", now, "after", (i + 1) * 3, "s; showing:", sh("dumpsys window policy | grep -m1 -iE 'showing='").strip()); check()
if not now or set(now) & set(before): raise SystemExit("did not connect again")
print("ALL STEPS DONE")
