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

def ime():
    return "mInputShown=true" in sh("dumpsys input_method | grep -m1 mInputShown")
def press(what):
    tap(what); time.sleep(2); print("   keyboard open:", ime(), "focus:", sh("dumpsys input_method | grep -m1 mServedView").strip()[:140], flush=True)
tap("^Home$"); time.sleep(3); tap("^Interact$"); time.sleep(2); press("^Keyboard$")
press("^Back$"); shot("spaces"); press("^Home$"); shot("home"); press("^Keyboard$"); write("one")
sh("input keyevent KEYCODE_BACK"); time.sleep(2); check(); print("   system back closes the keyboard:", not ime()); shot("system-back")
press("^Keyboard$"); press("^Watch$"); shot("watch"); press("^Interact$"); press("^Keyboard$"); press("^Shell 2$"); shot("shell-2"); press("^Shell$")
press("^Write a message$"); press("^Back$"); shot("spaces-from-message"); press("^Home$"); shot("home-again")
for i in range(3): press("^Keyboard$"); press("^Watch$"); press("^Interact$")
print("ALL STEPS DONE")
