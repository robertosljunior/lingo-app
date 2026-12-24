"""What happens to a learner whose phone gets the new version on top of the old one?

usage: python update.py <old.apk> <old models.json> <new.apk> <new models.json> <folder with recordings> <out>

A profile is made and a guided call is held in the version that was published last. Then the new one is installed over it, as
the phone does with a downloaded file, and has to open with the same person, the same call and the same marks, whether
its database is another one or the same. Both are built with the same key here; on a real phone the same is true, or Android refuses.
"""
from __future__ import annotations

import json
import os
import sqlite3
import subprocess
import sys
import time

import drive as D

TABLES = ("profile", "session", "turn", "evidence", "skill", "module", "review", "day")


def pull(name):
    """The database as it is on the phone, with what has not been written into the main file yet."""
    folder = os.path.join(D.OUT, name)
    os.makedirs(folder, exist_ok=True)
    for f in ("lingo.db", "lingo.db-wal", "lingo.db-shm"):
        data = subprocess.run(["adb", "exec-out", f"run-as {D.APP} cat databases/{f}"], stdout=subprocess.PIPE, timeout=60).stdout
        if data and not data.startswith(b"cat:"):
            open(os.path.join(folder, f), "wb").write(data)
    c = sqlite3.connect(os.path.join(folder, "lingo.db"))
    seen = {"version": c.execute("PRAGMA user_version").fetchone()[0], "whole": c.execute("PRAGMA integrity_check").fetchone()[0]}
    for t in TABLES:
        seen[t] = c.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0]
    seen["names"] = [r[0] for r in c.execute("SELECT name FROM profile")]
    seen["said"] = [r[0] for r in c.execute("SELECT text FROM turn WHERE byLearner = 1 ORDER BY id")]
    seen["marks"] = [r[0] for r in c.execute("SELECT overall FROM session ORDER BY id")]
    c.close()
    D.note(name, json.dumps({k: v for k, v in seen.items() if k != "said"}, ensure_ascii=False))
    return seen


def recordings(folder):
    D.sh(f"run-as {D.APP} mkdir -p files/mic")
    for f in sorted(os.listdir(folder)):
        with open(os.path.join(folder, f), "rb") as i:
            subprocess.run(["adb", "exec-in", f"run-as {D.APP} sh -c 'cat > files/mic/{f}'"], stdin=i, timeout=60, check=True)


def call(watch, name, turns):
    D.tap("Hoje")
    for _ in range(4):
        if D.find("Atender") is not None:
            break
        D.scroll()
    D.tap("Atender")
    return D.talk(watch, name, turns)


def main():
    old, old_catalog, new, new_catalog, mic, D.OUT = sys.argv[1:7]
    os.makedirs(D.OUT, exist_ok=True)
    print(D.adb("install", "-r", "-g", old, timeout=600).stdout.decode())
    D.put_models(old_catalog, False)
    recordings(mic)
    D.adb("logcat", "-G", "8M")
    D.adb("logcat", "-c")
    watch = D.Watch()
    watch.start()
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(12)
    D.tap(kind="EditText", wait=120)
    D.sh("input text Ana")
    D.sh("input keyevent BACK")
    time.sleep(1)
    for t in ("Continuar", "Continuar", "com tropeços", "Continuar", "Pronto"):
        D.tap(t)
    for _ in range(40):
        if D.find("Praticar") is not None:
            break
        n = D.find("Começar")
        if n is not None:
            D.sh("input tap %d %d" % D.middle(n))
        time.sleep(3)
    D.shot("old-home")
    ended = call(watch, "old", 6)
    # The old version writes its report before it shows it.
    time.sleep(20)
    D.sh("input keyevent HOME")
    time.sleep(5)
    D.sh(f"am force-stop {D.APP}")
    before = pull("before")

    print(D.adb("install", "-r", "-g", new, timeout=600).stdout.decode())
    version = D.sh(f"dumpsys package {D.APP} | grep versionName").strip()
    files = lambda c: [(f["path"], f["sha256"]) for p in json.load(open(c, encoding="utf8"))["packs"] if p["id"] != "mind" for f in p["files"]]  # noqa: E731
    # Most updates bring no new models: then nothing may have to be downloaded again.
    if files(old_catalog) != files(new_catalog):
        D.put_models(new_catalog, False)
    D.adb("logcat", "-c")
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(15)
    greeted = D.find("Ana") is not None
    D.shot("new-home")
    D.sh(f"am force-stop {D.APP}")
    after = pull("after")
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(8)
    D.tap("Progresso", wait=20)
    time.sleep(3)
    D.shot("new-progress")
    again = call(watch, "new", 3)
    D.shot("new-report")
    watch.go = False
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(D.log())
    r = {
        "installed over the old one": version, "a call in the old version ended well": ended, "the person is greeted": greeted,
        "database": [before["version"], after["version"]], "database whole": after["whole"] == "ok",
        "nothing is lost": all(after[t] >= before[t] for t in TABLES) and before["profile"] == 1 and before["turn"] >= 6,
        "names, sentences and marks are the same": all(after[k][:len(before[k])] == before[k] for k in ("names", "said", "marks")),
        "a call in the new version ended well": again,
    }
    D.note(json.dumps(r, indent=1, ensure_ascii=False))
    json.dump(r, open(os.path.join(D.OUT, "update.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    good = ended and greeted and again and r["database whole"] and r["nothing is lost"] and r["names, sentences and marks are the same"] and after["version"] >= before["version"]
    D.note("THE UPDATE KEEPS EVERYTHING" if good else "SOMETHING IS WRONG WITH THE UPDATE")
    sys.exit(0 if good else 1)


if __name__ == "__main__":
    main()
