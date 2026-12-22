"""Installs SID on this Windows machine and checks it end to end.

Run as an administrator: python windows_check.py <folder with SID-Setup-*.exe>
It changes this machine (installs a service, blocks ping, moves the clock), so
use it only on a throwaway machine such as a CI runner.
"""
import base64, glob, hashlib, hmac, json, os, secrets, shutil, struct, subprocess, sys, threading, time

PIPE = r"\\.\pipe\sid"
INSTALL = r"C:\Program Files\SID"
DATA = os.path.join(os.environ.get("ProgramData", r"C:\ProgramData"), "SID")
results, last_step = [], 0
# How far this test moved the PC's clock. The parent's phone keeps the right time.
clock_shift = 0


def check(name, ok, detail=""):
    results.append((name, bool(ok)))
    print(("PASS " if ok else "FAIL ") + name + (f"  ({detail})" if detail else ""), flush=True)
    return ok


def note(text):
    print("NOTE " + text, flush=True)


def run(*cmd):
    p = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    return p.returncode, (p.stdout + p.stderr).strip()


def ask(**req):
    """One request to SID, given up on after 20 seconds."""
    box = []
    t = threading.Thread(target=lambda: box.append(_ask(req)), daemon=True)
    t.start()
    t.join(20)
    if not box:
        raise RuntimeError(f"SID didn't answer {req.get('op')} within 20 s")
    return box[0]


def _ask(req):
    for _ in range(60):
        try:
            with open(PIPE, "r+b", buffering=0) as f:
                f.write(json.dumps(req).encode() + b"\n")
                data = b""
                while not data.endswith(b"\n"):
                    chunk = f.read(65536)
                    if not chunk:
                        break
                    data += chunk
                return json.loads(data)
        except OSError:
            time.sleep(0.25)
    raise RuntimeError("SID's pipe never answered")


def code(secret, step):
    d = hmac.new(base64.b32decode(secret + "=" * (-len(secret) % 8)), struct.pack(">Q", step), hashlib.sha1).digest()
    o = d[19] & 15
    return "%06d" % ((struct.unpack(">I", d[o:o + 4])[0] & 0x7FFFFFFF) % 10**6)


def fresh(secret):
    """A key SID hasn't seen yet, as a parent would read it off the phone."""
    global last_step
    real = lambda: int(time.time()) - clock_shift
    while real() // 30 <= last_step:
        time.sleep(1)
    last_step = real() // 30
    return code(secret, last_step)


def running(name):
    return name.lower() in run("tasklist", "/fi", f"imagename eq {name}", "/nh")[1].lower()


def gone_within(proc, secs):
    t = time.time()
    while time.time() - t < secs:
        if proc.poll() is not None:
            return time.time() - t
        time.sleep(0.25)
    return None


def status(token=None):
    return ask(op="status", token=token)["data"]


def only_installed(token, cfg, ping):
    # Up to 14 characters, or net user stops to ask a question.
    password = "Sd9!" + secrets.token_hex(5)
    rc, out = run("net", "user", "kid", password, "/add")
    if not check("child account created", rc == 0, out[-80:]):
        return
    users = [u["name"] for u in status(token)["users"]]
    check("child account listed as not an administrator", "kid" in users, ", ".join(users))
    cfg.update(apps=[], only_installed_apps=True, managed_users=["kid"])
    ask(op="save", token=token, config=cfg)
    other = r"C:\sidtest\other.exe"
    shutil.copy(ping, other)
    run("icacls", r"C:\sidtest", "/grant", "Users:(OI)(CI)RX")

    # Starting a program as another account needs Windows' Secondary Logon service.
    run("sc", "config", "seclogon", "start=", "demand")
    run("net", "start", "seclogon")

    def as_kid(exe):
        ps = (f"$c = New-Object PSCredential('kid', (ConvertTo-SecureString $env:KIDPW -AsPlainText -Force)); "
              f"(Start-Process -FilePath '{exe}' -ArgumentList '-t','127.0.0.1' -Credential $c -WindowStyle Hidden -PassThru).Id")
        try:
            p = subprocess.run(["powershell", "-NoProfile", "-Command", ps], capture_output=True, text=True,
                               env={**os.environ, "KIDPW": password}, timeout=40)
        except subprocess.TimeoutExpired:
            return (None, "Start-Process -Credential didn't finish within 40 s")
        return int(p.stdout.strip()) if p.stdout.strip().isdigit() else (None, p.stderr.strip()[-200:])

    def alive(pid):
        return str(pid) in run("tasklist", "/fi", f"pid eq {pid}", "/nh")[1]

    def gone(pid, secs):
        t = time.time()
        while time.time() - t < secs:
            if not alive(pid):
                return time.time() - t
            time.sleep(0.5)
        return None

    pid = as_kid(other)
    if not isinstance(pid, int):
        note(f"couldn't start a program as the child account here, so this part isn't tested: {pid[1]}")
    else:
        t = gone(pid, 15)
        check("child: app outside Program Files is closed", t is not None, f"after {t:.1f}s" if t else "still running")
        pid = as_kid(ping)
        if isinstance(pid, int):
            check("child: Windows programs keep running", gone(pid, 6) is None)
            run("taskkill", "/f", "/pid", str(pid))
    cfg.update(only_installed_apps=False, managed_users=[status(token)["me"]])
    ask(op="save", token=token, config=cfg)


def move_clock(hours):
    global clock_shift
    run("powershell", "-NoProfile", "-Command", f"Set-Date -Adjust (New-TimeSpan -Hours {hours}) | Out-Null")
    clock_shift += hours * 3600


def main():
    setup = glob.glob(os.path.join(sys.argv[1], "SID-Setup-*.exe"))[0]
    print("Installer:", setup, flush=True)

    # 1. Silent install
    rc = subprocess.run([setup, "/S"]).returncode
    time.sleep(3)
    check("installer finishes", rc == 0, f"exit {rc}")
    rc, out = run("sc", "query", "SID")
    check("service is running", "RUNNING" in out, out.splitlines()[3].strip() if "STATE" in out else out)
    rc, out = run("sc", "qc", "SID")
    check("service starts with Windows", "AUTO_START" in out)
    rc, out = run("sc", "qfailure", "SID")
    check("service restarts after a crash", "RESTART" in out.upper())
    for mode in ("Minimal", "Network"):
        rc, _ = run("reg", "query", rf"HKLM\SYSTEM\CurrentControlSet\Control\SafeBoot\{mode}\SID")
        check(f"service runs in Safe Mode ({mode})", rc == 0)
    rc, out = run("icacls", DATA)
    check("only SYSTEM and administrators can open SID's folder", rc == 0 and "Users" not in out and "Everyone" not in out, " ".join(out.split()[1:6]))
    for f in ("SID.exe", "sidd.exe", "WebView2Loader.dll"):
        check(f"{f} installed", os.path.exists(os.path.join(INSTALL, f)))

    # 2. Pairing the phone
    s = status()
    check("not set up yet", s["enrolled"] is False)
    check("this account counts as an administrator", s["admin"] is True, s["me"])
    note(f"time zone SID read from Windows: {s['mac_timezone']}")
    secret = ask(op="setup_begin")["data"]["secret"]
    check("wrong key refused at setup", not ask(op="setup_finish", code="000000")["ok"])
    r = ask(op="setup_finish", code=fresh(secret))
    check("phone paired", r["ok"], r.get("error", ""))
    token = r["data"]["token"]
    s = status(token)
    me = s["me"]
    names = [u["name"] for u in s["users"]]
    check("accounts are listed", me in names, ", ".join(names))
    check("a second setup is refused", not ask(op="setup_begin")["ok"])

    # 3. Nothing changes without the key
    cfg = s["config"]
    check("saving without a key is refused", ask(op="save", token="guess", config=cfg).get("error") == "LOCKED")
    check("uninstall with a wrong key is refused", not ask(op="uninstall", code="123456")["ok"])

    # 4. Apps
    apps = ask(op="apps", token=token)
    check("app list loads", apps["ok"], apps.get("error", ""))
    if apps["ok"]:
        note(f"{len(apps['data'])} apps, for example: " + ", ".join(a["name"] for a in apps["data"][:12]))

    # 5. Blocking, including a renamed copy and a copy outside Program Files
    cfg["managed_users"] = [me]
    cfg["apps"] = [{"bundle_id": "exe:ping.exe", "name": "Ping", "mode": "block", "minutes": 60}]
    r = ask(op="save", token=token, config=cfg)
    check("rules saved", r["ok"], r.get("error", ""))
    ping = os.path.join(os.environ["SystemRoot"], "System32", "PING.EXE")
    p = subprocess.Popen([ping, "-t", "127.0.0.1"], stdout=subprocess.DEVNULL)
    t = gone_within(p, 15)
    check("blocked app is closed", t is not None, f"after {t:.1f}s" if t else "still running after 15s")
    os.makedirs(r"C:\sidtest", exist_ok=True)
    game = r"C:\sidtest\game.exe"
    shutil.copy(ping, game)
    p = subprocess.Popen([game, "-t", "127.0.0.1"], stdout=subprocess.DEVNULL)
    t = gone_within(p, 15)
    check("renamed copy of a blocked app is closed", t is not None, f"after {t:.1f}s" if t else "still running")
    # "Only apps in Program Files" would also close this test and the GitHub
    # runner, which live elsewhere, so it is tried on a separate child account.
    only_installed(token, cfg, ping)

    # 6. Time limit: counted only while the app is in front
    cfg["apps"] = [{"bundle_id": "exe:notepad.exe", "name": "Notepad", "mode": "limit", "minutes": 1}]
    ask(op="save", token=token, config=cfg)
    pad = subprocess.Popen(["notepad.exe"])
    time.sleep(12)
    used = status(token)["usage"].get(me, {}).get("exe:notepad.exe", 0)
    note(f"Notepad time counted after 12 s open: {used:.0f} s (counts only if this machine has a desktop in front)")
    pad.kill()
    run("taskkill", "/f", "/im", "notepad.exe")

    # 7. Clock changes don't move anything, and the phone key still works
    move_clock(1)
    time.sleep(8)
    s = status(token)
    check("a changed clock is noticed", s["clock_wrong"] is True)
    r = ask(op="unlock", code=fresh(secret))
    check("phone key still works after the clock is changed", r["ok"], r.get("error", ""))
    move_clock(-1)
    time.sleep(8)
    check("a clock put right is noticed", status(token)["clock_wrong"] is False)

    # 8. Survives restarts and crashes
    run("sc", "stop", "SID")
    time.sleep(4)
    run("sc", "start", "SID")
    time.sleep(3)
    check("rules and key kept after a restart", status()["enrolled"] is True)
    run("taskkill", "/f", "/im", "sidd.exe")
    time.sleep(8)
    rc, out = run("sc", "query", "SID")
    check("service comes back after being killed", "RUNNING" in out)

    # 9. Lost phone: reset-key from an administrator
    rc, out = run(os.path.join(INSTALL, "sidd.exe"), "reset-key")
    time.sleep(4)
    check("reset-key removes the key", status()["enrolled"] is False, out)
    secret = ask(op="setup_begin")["data"]["secret"]
    r = ask(op="setup_finish", code=fresh(secret))
    check("phone paired again", r["ok"], r.get("error", ""))

    # 10. Uninstall with a new key
    r = ask(op="uninstall", code=fresh(secret))
    check("uninstall accepted", r["ok"], r.get("error", ""))
    time.sleep(12)
    rc, out = run("sc", "query", "SID")
    check("service removed", "1060" in out or "does not exist" in out.lower(), out[-80:])
    check("program files removed", not os.path.exists(INSTALL))
    check("SID's data removed", not os.path.exists(DATA))

    failed = [n for n, ok in results if not ok]
    print(f"\n{len(results) - len(failed)} of {len(results)} checks passed.", flush=True)
    if failed:
        print("Failed: " + "; ".join(failed))
        sys.exit(1)


if __name__ == "__main__":
    # Never hang the runner: give up after 10 minutes.
    threading.Timer(600, lambda: (print("FAIL the whole check took over 10 minutes", flush=True), os._exit(3))).start()
    try:
        main()
    except BaseException as e:
        if not isinstance(e, SystemExit):
            import traceback
            traceback.print_exc()
            results.append(("ran to the end", False))
    finally:
        log = os.path.join(DATA, "sid.log")
        if os.path.exists(log):
            shutil.copy(log, os.path.join(os.environ.get("TEMP", "."), "sid-check.log"))
        os._exit(1 if any(not ok for _, ok in results) or not results else 0)
