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

step("theme"); tap("^Menu$"); tap("Settings"); tap("^Acme$"); tap("^Back$"); tap("^denoise on my phone$"); time.sleep(4); tap("^Tab 2, "); time.sleep(3)
b = find("^Tab 2, ")["bounds"]
for n in nodes():
    if n["bounds"] == b: print("   node:", {k: v for k, v in n.items() if v not in ("", "false") and k != "bounds"})
tap("^Interact$"); time.sleep(2); shot("before")
step("font"); tap("^Back$"); tap("^Menu$"); tap("Settings"); tap("^Font$"); time.sleep(4); shot("font"); tap("^Inconsolata$"); time.sleep(3); shot("inconsolata")
sh("settings put system font_scale 1.5"); time.sleep(6); check(); shot("font-big"); sh("settings put system font_scale 1.0"); time.sleep(5)
tap("^Done$"); time.sleep(3); check(); shot("after")
print("ALL STEPS DONE")
