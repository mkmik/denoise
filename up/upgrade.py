import fcntl, json, os, socket, struct, subprocess, sys, termios, threading, time
D = os.environ["D"]; bad = 0
def frame(t, p=b""): return struct.pack("<IB", 1 + len(p), t) + p
def run(*a): return subprocess.run(a, capture_output=True, text=True, timeout=60)
class Client:
    def __init__(self, sock, cols, rows, rw):
        self.s = socket.socket(socket.AF_UNIX); self.s.connect(sock); self.got = b""; self.open = True
        self.s.sendall(frame(1, struct.pack("<HHB", cols, rows, rw)))
        def f():
            try:
                while d := self.s.recv(65536): self.got += d
            except OSError: pass
            self.open = False
        threading.Thread(target=f, daemon=True).start()
for v in sys.argv[1:]:
    old, new = f"{D}/den-{v}", f"{D}/den-new"
    for kind, cmd in {"shell": ["/bin/bash", "--norc"], "fullscreen": ["/usr/bin/vim", "-u", "NONE", "/etc/services"], "busy": ["/bin/bash", "-c", "i=0; while :; do i=$((i+1)); printf '\\033[3%dm line %d ⏺ ✻ é 日本\\033[0m\\n' $((i%8)) $i; [ $((i%50)) = 0 ] && sleep .05; done"]}.items():
        name = f"{v}-{kind}"; spec = f"{D}/{name}.yaml"; why = []
        try:
            open(spec, "w").write("apiVersion: den.mkm.pub/v1alpha1\nkind: Den\nmetadata: " + json.dumps({"name": name}) + "\nspec: " + json.dumps({"command": cmd, "size": {"cols": 120, "rows": 40}}) + "\n")
            r = run(old, "apply", "-f", spec); assert r.returncode == 0, r.stderr; time.sleep(1)
            st = json.loads(run(new, "get", "-f", spec, "-o", "json").stdout)["status"]
            mac = Client(st["socket"], 160, 45, 1); time.sleep(.5); watch = Client(st["socket"], 80, 24, 0); time.sleep(.5)
            if kind == "shell":
                run(new, "send", "-f", spec, "X=kept; for i in $(seq 200); do echo row $i; done; echo end-of-rows"); time.sleep(1.5)
            before = run(new, "logs", "-f", spec).stdout
            u = run(new, "upgrade", "-f", spec); time.sleep(1.5)
            if u.returncode: why.append("upgrade: " + u.stderr.strip())
            now = json.loads(run(new, "get", "-f", spec, "-o", "json").stdout)["status"]
            after = run(new, "logs", "-f", spec).stdout
            if now["pid"] != st["pid"] or now["phase"] != "Running": why.append(f"program {st['pid']} -> {now}")
            os.kill(st["pid"], 0)
            if not mac.open or not watch.open: why.append("a client was cut off")
            if kind != "busy" and before != after: why.append(f"screen changed: {len(before)} -> {len(after)} characters")
            seen = len(watch.got)
            if kind == "shell":
                mac.s.sendall(frame(4, b"echo X=$X $(stty size)\r")); time.sleep(1); t = run(new, "logs", "-f", spec).stdout
                if "X=kept 45 160" not in t: why.append("typing: " + t[-200:])
            if kind == "fullscreen":
                mac.s.sendall(frame(4, b":echo 'still '.'here'\r")); time.sleep(1); t = run(new, "logs", "-f", spec).stdout
                if "still here" not in t: why.append("vim: " + t[-200:])
            if kind == "busy": time.sleep(1)
            if len(watch.got) == seen: why.append("nothing new reached the client")
            again = run(new, "upgrade", "-f", spec)
            if again.returncode: why.append("a second upgrade: " + again.stderr.strip())
        except Exception as e: why.append(f"{type(e).__name__}: {e}")
        bad += bool(why); print("UPGRADE", name, u.stdout.strip() if "u" in dir() else "", "OK" if not why else "BAD " + " / ".join(why), flush=True)
        run(new, "delete", "-f", spec)
print("BAD:", bad); sys.exit(1 if bad else 0)
