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

step("panel"); tap("^Home$"); time.sleep(3); tap("^Interact$"); time.sleep(3); tap("^Keyboard$"); time.sleep(2); write("ls -la /")
tap("^More keys$"); time.sleep(1); shot("panel"); tap("^Choose keys"); shot("choosing"); upper("^Enter$"); upper("^Shift Tab$"); shot("chose"); print("   bar:", bar())
tap("^Done$"); shot("done"); write("echo two", enter=False); tap_bar(0); shot("enter-from-bar")
step("big letters"); sh("settings put system font_scale 1.5"); time.sleep(5); check(); print("   bar:", bar())
if not find("Choose keys"): tap("^More keys$")
time.sleep(1); shot("big-panel"); tap("^Choose keys"); shot("big-choosing"); tap("^Done$"); sh("settings put system font_scale 1.0"); time.sleep(4); check()
step("sideways"); sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(4); check()
if not find("Choose keys"): tap("^More keys$")
time.sleep(1); shot("sideways"); tap("^Choose keys"); time.sleep(1); shot("sideways-choosing"); sh("settings put system user_rotation 0"); time.sleep(4); check(); print("   bar:", bar())
print("ALL STEPS DONE")
