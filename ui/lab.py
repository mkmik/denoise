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

step("the old version"); connect("runner@10.0.2.2:2222", authorize); shot("old")
tap("^Menu$"); tap("Settings"); tap("^Add a connection"); x, y = middle(wait("user@host, or")); sh(f"input tap {x} {y}"); time.sleep(1); sh("input text 'runner@10.0.2.2:2223'"); time.sleep(1)
x, y = middle(wait("^Name, if")); sh(f"input tap {x} {y}"); time.sleep(1); sh("input text 'box'"); time.sleep(1); sh("input keyevent KEYCODE_BACK"); time.sleep(1); tap("^Connect$"); time.sleep(2)
if find("Yes, trust this key"): tap("Yes, trust this key")
time.sleep(6); pin(); time.sleep(4); see("old-two")

step("update"); print(adb("install", "-r", "app.apk", timeout=200)); unlock(); start(); time.sleep(8)
asked = pin(); print("    asked for the PIN:", asked); time.sleep(6)
if not find("^Menu$"): sh("input keyevent KEYCODE_BACK"); time.sleep(2)
see("updated"); print("    logins:", len(logins()))
step("settings")
while not find("^Menu$"): sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
tap("^Menu$"); tap("Settings"); see("settings")
tap("^denoise$"); time.sleep(3); see("old-key"); tap("^Delete this key"); see("cannot-delete"); tap("^OK$"); tap("^Back$")
step("make a key"); tap("^Make a key"); see("make"); tap("^Make the key$"); time.sleep(6); see("new-key"); files()
name = sh("getprop ro.product.model").strip(); print("    model:", name)
step("the first machine"); after(r"^10\.0\.2\.2:2222$", "^Add and use$"); time.sleep(8); see("taken"); files()
step("the other machine"); after("^box$", "^Add and use$"); time.sleep(8); see("elsewhere"); files()
tap("^Copy$"); time.sleep(1); there("^Copied$")
line = [l for l in open(KNOWN).read().splitlines() if name in l][-1].replace("no-X11-forwarding ", "")
with open(ELSE, "a") as f: f.write(line + "\n")
after("^box$", "^Check again$"); time.sleep(4); see("known-there"); after("^box$", "^Use it$"); time.sleep(8); see("both"); files()
step("the pages of the connection and the old key"); tap("^Back$"); time.sleep(1); see("settings-after"); tap(r"^box$"); time.sleep(4); see("connection"); tap("^Back$")
tap("^denoise$"); time.sleep(5); see("old-key-after"); tap("^Delete this key"); time.sleep(3); see("delete"); tap("^Delete$"); time.sleep(5); see("deleted"); files()
step("start with the new key"); sh("am force-stop pub.mkm.denoise"); time.sleep(65); start(); time.sleep(6); there("Unlock the SSH key", False); see("no-question"); print("    logins:", len(logins()))
step("reconnect while the phone is locked"); sh("input keyevent KEYCODE_SLEEP"); time.sleep(65)
print("    showing:", sh("dumpsys window policy | grep -m1 -iE 'showing='").strip()); before = logins(); subprocess.run("pkill -f 'sshd.*: runner'", shell=True); time.sleep(2); print("    before", len(before), "cut", len(logins()))
for i in range(15):
    time.sleep(10)
    if len(logins()) >= 2: break
print("    back after", (i + 1) * 10, "s:", len(logins())); check()
step("a key that asks"); unlock(); start()
while not find("^Menu$"): sh("input keyevent KEYCODE_BACK"); time.sleep(1.5)
tap("^Menu$"); tap("Settings"); tap("^Make a key"); time.sleep(1); there("There is a key with this name"); x, y = middle(find("^" + re.escape(name) + "$")); sh(f"input tap {x} {y}"); sh("input keyevent KEYCODE_MOVE_END"); sh("input text ' asks'"); time.sleep(1); sh("input keyevent KEYCODE_BACK"); time.sleep(1)
tap("^Ask for my fingerprint$"); see("asks"); tap("^Make the key$"); time.sleep(6); after(r"^10\.0\.2\.2:2222$", "^Add and use$"); time.sleep(8); print("    asked:", pin()); time.sleep(5); see("asks-taken"); files()
sh("am force-stop pub.mkm.denoise"); time.sleep(70); start(); time.sleep(5); there("Unlock the SSH key"); shot("question"); pin(); time.sleep(6); see("answered")
step("a new installation"); sh("pm clear pub.mkm.denoise"); start(); see("first"); key = wait("^ecdsa-sha2")["text"]
with open(KNOWN, "a") as f: f.write(key + "\n")
x, y = middle(wait("user@host, or")); sh(f"input tap {x} {y}"); time.sleep(1); sh("input text 'runner@10.0.2.2:2222'"); time.sleep(1); sh("input keyevent KEYCODE_BACK"); time.sleep(1); tap("^Connect$")
for _ in range(20):
    check(); there("Unlock the SSH key", False)
    if find("Yes, trust this key"): tap("Yes, trust this key")
    if find("^Home$"): break
    time.sleep(1)
see("first-connected"); there("^Home$")
print("ALL STEPS DONE")
