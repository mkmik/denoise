import os, sys, time
sys.path.insert(0, os.path.dirname(__file__))
from phone import *

def authorize(key):
    with open(os.path.expanduser("~/.ssh/authorized_keys"), "a") as f: f.write(key + "\n")

def write(text, enter=True):
    sh(f"input text '{text}'"); time.sleep(1)
    if enter: sh("input keyevent KEYCODE_ENTER")
    time.sleep(2); check()

def step(name):
    print(f"--- {name}", flush=True)

W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
def touch(x, y): sh(f"input tap {int(W*x)} {int(H*y)}"); time.sleep(1); check()

connect("runner@10.0.2.2:2222", authorize)

def bar():
    """The keys in the bar, from left to right."""
    all_ = nodes(); y = middle(find("^Interact$", all_))[1]
    row = [n for n in all_ if n.get("content-desc") and abs(middle(n)[1] - y) < 25]
    return [n["content-desc"] for n in sorted(row, key=lambda n: middle(n)[0])]
def tap_bar(i):
    all_ = nodes(); y = middle(find("^Interact$", all_))[1]
    row = sorted([n for n in all_ if n.get("content-desc") and abs(middle(n)[1] - y) < 25], key=lambda n: middle(n)[0])
    x, y = middle(row[i + 1]); sh(f"input tap {x} {y}"); time.sleep(1.5); check()
def upper(what):
    """Taps the topmost one: in the panel, not in the bar."""
    n = min((n for n in nodes() if re.search(what, n.get("content-desc", ""))), key=lambda n: middle(n)[1])
    x, y = middle(n); sh(f"input tap {x} {y}"); time.sleep(1.5); check()

step("watch"); tap("^Home$"); time.sleep(3); shot("watch")
sh(f"input tap {W//2} {int(H*.3)}"); shot("watch-tapped")
step("interact"); tap("^Interact$"); time.sleep(3); shot("interact"); print("   bar:", bar())
tap("^Keyboard$"); time.sleep(2); write("ls -la /", enter=True); shot("keyboard")
step("panel"); tap("^More keys$"); time.sleep(1); shot("panel-keyboard")
write("echo one", enter=False); upper("^Enter$"); shot("enter-from-panel")
upper("^Pipe$"); upper("^Tilde$"); upper("^Control C$"); shot("panel-keys")
upper("^Alt$"); shot("alt-held"); upper("^Alt$")
step("choose"); tap("^Choose keys for the bar$"); shot("choosing")
upper("^Paste$"); print("   bar:", bar()); shot("chose-one")
upper("^Up$"); upper("^Down$"); print("   bar:", bar()); shot("chose-three")
tap_bar(0); shot("picked-first"); upper("^Enter$"); print("   bar:", bar())
tap("^Done$"); shot("chosen"); tap("^More keys$"); time.sleep(1); shot("panel-closed"); print("   bar:", bar())
write("echo two", enter=False); tap("^Enter$"); shot("enter-from-bar")
step("back closes the panel"); tap("^More keys$"); tap("^Choose keys"); 
tap("^Keyboard$"); time.sleep(1); sh("input keyevent KEYCODE_BACK"); time.sleep(1); print("   choosing:", bool(find("Tap a place"))); sh("input keyevent KEYCODE_BACK"); time.sleep(1); print("   panel:", bool(find("Choose keys"))); shot("back-twice")
step("message and panel"); tap("^Write a message$"); time.sleep(1); tap("^More keys$"); time.sleep(1); shot("message-and-panel")
step("the crash"); 
for i in range(4): tap("^Interact$"); time.sleep(1); check(); tap("^Interact$"); time.sleep(1); tap("^Keyboard$"); time.sleep(1)
shot("after-toggles"); tap("^Keyboard$")
step("sideways"); sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(4); check(); shot("sideways"); print("   bar:", bar())
tap("^More keys$"); time.sleep(1); shot("sideways-panel"); tap("^More keys$")
sh("settings put system user_rotation 0"); time.sleep(4); check()
step("big letters"); sh("settings put system font_scale 1.5"); time.sleep(5); check(); shot("big-letters"); print("   bar:", bar()); tap("^More keys$"); time.sleep(1); shot("big-letters-panel"); tap("^More keys$"); sh("settings put system font_scale 1.0"); time.sleep(4)
step("acme and restart"); tap("^Back$"); tap("^Menu$"); tap("Settings"); tap("^Acme$")
sh("am force-stop pub.mkm.denoise"); time.sleep(1); unlock(); sh("am start -n pub.mkm.denoise/.MainActivity"); time.sleep(6)
if find("Unlock the SSH key"): sh(f"input text {PIN}"); sh("input keyevent KEYCODE_ENTER"); time.sleep(3)
tap("^Home$"); time.sleep(4); shot("acme"); print("   bar:", bar())
tap("^More keys$"); time.sleep(1); shot("acme-panel"); tap("^Choose keys"); shot("acme-choosing"); tap("^Done$"); tap("^More keys$")
print("ALL STEPS DONE")
