"""Installs SID on a GitHub Mac, then tries to stop and delete it the ways an
administrator could, and checks it comes back, notes each one, tells the
parent's computer, and goes away for good only with the key.

Run as an administrator who can use sudo without a password:
    python3 .github/mac_check.py build/SID.pkg
"""
import base64, hashlib, hmac, http.server, json, os, socket, struct, subprocess, sys, threading, time

PKG = sys.argv[1]
SOCK = "/var/run/sid.sock"
DAEMON, GUARD = "com.sidcon.sid.daemon", "com.sidcon.sid.guard"
FILES = ["/Applications/SID.app", "/Library/PrivilegedHelperTools/" + DAEMON, "/Library/LaunchDaemons/" + DAEMON + ".plist",
         "/Library/PrivilegedHelperTools/" + GUARD, "/Library/LaunchDaemons/" + GUARD + ".plist"]
passed, failed = [], []
last_step = 0


def check(name, ok, detail=""):
    (passed if ok else failed).append(name)
    print(("PASS " if ok else "FAIL ") + name + (f": {detail}" if detail and not ok else ""), flush=True)


def run(*cmd):
    p = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    return p.returncode, (p.stdout + p.stderr).strip()


def sudo(*cmd):
    return run("sudo", *cmd)


def ask(**req):
    for _ in range(80):
        try:
            with socket.socket(socket.AF_UNIX) as s:
                s.settimeout(20)
                s.connect(SOCK)
                s.sendall(json.dumps(req).encode() + b"\n")
                data = b""
                while not data.endswith(b"\n"):
                    chunk = s.recv(65536)
                    if not chunk:
                        break
                    data += chunk
                return json.loads(data)
        except OSError:
            time.sleep(0.25)
    raise RuntimeError("SID's socket never answered")


def code(secret, step):
    d = hmac.new(base64.b32decode(secret + "=" * (-len(secret) % 8)), struct.pack(">Q", step), hashlib.sha1).digest()
    o = d[19] & 15
    return "%06d" % ((struct.unpack(">I", d[o:o + 4])[0] & 0x7FFFFFFF) % 10**6)


def fresh(secret):
    global last_step
    while int(time.time()) // 30 <= last_step:
        time.sleep(1)
    last_step = int(time.time()) // 30
    return code(secret, last_step)


def loaded(label):
    return sudo("launchctl", "print", "system/" + label)[0] == 0


def until(test, seconds):
    end = time.time() + seconds
    while time.time() < end:
        if test():
            return True
        time.sleep(1)
    return test()


def install():
    rc, out = sudo("installer", "-pkg", PKG, "-target", "/")
    check("installer finished", rc == 0, out[-400:])
    check("service answers", until(lambda: os.path.exists(SOCK) and ask(op="status").get("ok"), 30))
    check("guard is running", until(lambda: loaded(GUARD), 40))


# A relay on this machine that only counts what SID leaves in it.
puts = []


class Relay(http.server.BaseHTTPRequestHandler):
    def do_PUT(self):
        body = self.rfile.read(int(self.headers.get("content-length", 0)))
        puts.append((self.path, body))
        self.send_response(204)
        self.end_headers()

    def do_GET(self):
        self.send_response(404)
        self.end_headers()

    def log_message(self, *a):
        pass


relay = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Relay)
threading.Thread(target=relay.serve_forever, daemon=True).start()
address = f"http://127.0.0.1:{relay.server_port}"

install()
secret = ask(op="setup_begin")["data"]["secret"]
check("set up with a key", ask(op="setup_finish", code=fresh(secret)).get("ok"))


def unlocked():
    r = ask(op="unlock", code=fresh(secret))
    assert r.get("ok"), r
    return r["data"]["token"]


def alerts():
    s = ask(op="status", token=unlocked())["data"]
    return [a["what"] for a in s["alerts"]]


# Updating SID is not tampering.
install()
check("an update leaves no alerts", alerts() == [], alerts())

token = unlocked()
r = ask(op="report_on", token=token, relay=address)
check("report turned on", r.get("ok") and r["data"]["link"].startswith(address + "#"), r)
check("status reaches the relay", until(lambda: any(p.endswith("/status") for p, _ in puts), 80), puts)
s = ask(op="status")["data"]["report"]
check("the link is hidden while locked", s and s["link"] is None, s)

# What an administrator might try.
sudo("launchctl", "bootout", "system/" + DAEMON)
check("service comes back after bootout", until(lambda: loaded(DAEMON) and ask(op="status").get("ok"), 30))
sudo("launchctl", "bootout", "system/" + GUARD)
check("guard comes back after bootout", until(lambda: loaded(GUARD), 30))
sudo("chflags", "-R", "noschg", "/Applications/SID.app")
sudo("rm", "-rf", "/Applications/SID.app")
check("deleted app is put back", until(lambda: os.path.exists("/Applications/SID.app/Contents/MacOS/SID"), 30))
sudo("launchctl", "disable", "system/" + DAEMON)
check("turned-off service is turned back on", until(lambda: DAEMON not in [l.split('"')[1] for l in sudo("launchctl", "print-disabled", "system")[1].splitlines() if '"' in l and ("=> disabled" in l or "=> true" in l)], 30))
pid = sudo("launchctl", "print", "system/" + DAEMON)[1]
sudo("pkill", "-9", "-f", "/Library/PrivilegedHelperTools/" + DAEMON + "$")
check("service comes back after kill -9", until(lambda: ask(op="status").get("ok"), 20))

time.sleep(12)
seen = alerts()
print("alerts:", seen)
for words in ["SID's service was stopped", "SID's guard was stopped", "The SID app was deleted", "was turned off"]:
    check(f"noted: {words}", any(words in a for a in seen), seen)

# Only the key removes it.
before = len(puts)
r = ask(op="uninstall", code=fresh(secret))
check("uninstall with the key", r.get("ok"), r)
check("everything is gone", until(lambda: not any(os.path.exists(f) for f in FILES) and not loaded(DAEMON) and not loaded(GUARD), 30),
      [f for f in FILES if os.path.exists(f)])
time.sleep(20)
check("nothing comes back", not any(os.path.exists(f) for f in FILES) and not loaded(DAEMON) and not loaded(GUARD))
check("the parent's computer was told", len(puts) > before, puts[before:])

print(f"\n{len(passed)} of {len(passed) + len(failed)} checks passed.")
sys.exit(1 if failed else 0)
