import os, sys, time, traceback
sys.path.insert(0, os.path.dirname(__file__))
from phone import *

def authorize(key):
    with open(os.path.expanduser("~/.ssh/authorized_keys"), "a") as f: f.write(key + "\n")

connect("runner@10.0.2.2:2222", authorize)
shot("spaces")
tap("^Home$"); time.sleep(3); shot("watching")
tap("Type here"); time.sleep(3); shot("typing")
sh("input text ls"); sh("input keyevent KEYCODE_ENTER"); time.sleep(2); shot("typed")
tap("^Done$"); time.sleep(3); check(); shot("done")
tap("Type here"); time.sleep(3)
tap("^Keyboard$"); time.sleep(2); shot("keyboard-closed")
tap("^Done$"); time.sleep(3); check(); shot("done-2")
print("no crash with the two plain ways")
