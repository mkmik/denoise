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

def there(what, yes=True):
    if bool(find(what)) != yes: shot("wrong"); print("on screen:", texts()); raise SystemExit(f"{what!r} should {'' if yes else 'not '}be there")
def tabs():
    all_ = nodes(); on = {n["bounds"] for n in all_ if n["selected"] == "true"}
    r = [(n["content-desc"], n["bounds"], n["bounds"] in on) for n in all_ if n.get("content-desc", "").startswith("Tab ")]
    print("   tabs:", r); return r
def ime(): return "mInputShown=true" in sh("dumpsys input_method | grep mInputShown")

W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
print("density", sh("wm density"))

connect("runner@10.0.2.2:2222", authorize)

step("theme"); tap("^Menu$"); tap("Settings"); tap("^Acme$"); tap("^Back$"); shot("spaces")
step("two tabs"); tap("^Home$"); time.sleep(4); shot("two"); tabs()
tap("^Interact$"); time.sleep(3); tap("^Keyboard$"); time.sleep(2); write("tty; stty size"); shot("typed"); print("   keyboard:", ime())
tap("^Home$"); time.sleep(1); shot("name-with-keyboard"); there("^Rename Space$"); print("   keyboard:", ime())
sh("input keyevent KEYCODE_BACK"); time.sleep(2); print("   keyboard after Back:", ime()); shot("after-back")
if find("^Rename Space$"): sh("input keyevent KEYCODE_BACK"); time.sleep(1)
there("^Rename Space$", False); there("^Tab 1, ")
if not ime(): tap("^Keyboard$"); time.sleep(2)
write("stty size"); shot("same-size")
tap("^Home$"); sh(f"input tap {W//2} {int(H*.5)}"); time.sleep(1.5); check(); there("^Rename Space$", False); print("   keyboard after a tap beside it:", ime())
tap("^Tab 2, "); time.sleep(3); tabs(); shot("second")
step("rename from the panel"); tap("^Home$"); tap("^Rename Space$"); time.sleep(1); shot("rename"); sh("input keyevent KEYCODE_MOVE_END"); write("New", enter=False); tap("^Rename$"); time.sleep(2); shot("renamed"); there("^NewHome$|^HomeNew$")
if find("^Rename Space$"): sh("input keyevent KEYCODE_BACK"); time.sleep(1)
step("no crash with the keyboard open"); there("^Tab 1, "); tap("^Tab 1, "); time.sleep(3); tap("^Back$"); time.sleep(2)
step("five kinds"); tap("^denoise on my phone$"); time.sleep(4); shot("five"); tabs()
for i in (2, 3, 4, 5): tap(f"^Tab {i}, "); time.sleep(3); shot(f"five-{i}")
tap("^denoise on my phone$"); shot("five-named")
tap("Pull requests"); time.sleep(3); there("^Rename Space$", False); tap("^denoise on my phone$"); shot("over-a-page"); tap("^htop$"); time.sleep(3); tabs(); shot("picked-3")
step("the font panel"); tap("^Interact$"); time.sleep(2); tap("^Back$"); tap("^Menu$"); tap("Settings"); tap("^Font$"); time.sleep(4); shot("font"); tap("^Done$"); time.sleep(2)
step("big letters"); sh("settings put system font_scale 1.5"); time.sleep(6); check(); shot("big"); tabs()
n = find("^denoise on my phone$"); 
if n: tap("^denoise on my phone$"); shot("big-named"); sh("input keyevent KEYCODE_BACK")
sh("settings put system font_scale 1.0"); time.sleep(5); check()
step("sideways"); sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(5); check(); shot("sideways"); tap("^denoise on my phone$"); shot("sideways-named"); sh("input keyevent KEYCODE_BACK"); sh("settings put system user_rotation 0"); time.sleep(4); check()
step("nine tabs"); tap("^Back$"); time.sleep(2); tap("^A Space with"); time.sleep(4); shot("nine"); tabs()
tap("^A Space with"); shot("nine-named"); tap("^shell 9$|^My own title$"); time.sleep(3); shot("nine-5"); tabs()
for _ in range(3): sh(f"input swipe {int(W*.9)} {int(H*.4)} {int(W*.1)} {int(H*.4)} 150"); time.sleep(2)
check(); shot("nine-swiped"); tabs()
step("dark"); tap("^Back$"); tap("^Menu$"); tap("Settings"); tap("^Dark$"); tap("^Back$"); tap("^denoise on my phone$"); time.sleep(4); shot("dark"); tap("^denoise on my phone$"); shot("dark-named")
print("ALL STEPS DONE")
