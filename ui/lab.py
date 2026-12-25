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
tap("^Home$"); time.sleep(3); tap("^Interact$"); time.sleep(2)
for i in range(4): press("^Keyboard$")
shot("after-4")
press("^Keyboard$"); write("one"); print("   after typing:", ime()); press("^Keyboard$"); write("two"); print("   after typing closed:", ime()); press("^Keyboard$"); shot("typed-while-closed")
if not ime(): press("^Keyboard$")
print("back to spaces with it open:", ime()); press("^Back$"); shot("spaces"); press("^Home$"); shot("home"); press("^Keyboard$"); press("^Keyboard$"); shot("twice")
press("^Write a message$"); shot("message"); press("^Keyboard$"); press("^Keyboard$"); shot("message-twice"); press("^Write a message$")
print("ALL STEPS DONE")
