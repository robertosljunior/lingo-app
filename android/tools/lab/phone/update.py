"""What happens to a learner whose phone gets the new version on top of the old one?

usage: python update.py <old.apk> <old models.json> <new.apk> <new models.json> <folder with recordings> <out>

Two profiles are made in the version from before, a grown-up with a guided call and a child with other choices. A second call is left
in the middle of its marks: the app is stopped as soon as somebody hangs up. Then the new version is installed over it, as the phone
does with a downloaded file. It has to open with the same people, the same calls, the same marks and the same choices, finish the marks
that were left open, once, and turn on nothing that nobody asked for. Both versions are built with the same key here; on a real phone the
same is true, or Android refuses.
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
    # For each call: answers, how many of them are judged, whether it is counted, and how much was learned from it.
    seen["calls"] = [list(r) for r in c.execute("SELECT s.id, COUNT(t.id), COUNT(t.assessmentJson), s.endedAt > 0, (SELECT COUNT(*) FROM evidence e WHERE e.sessionId = s.id) FROM session s JOIN turn t ON t.sessionId = s.id AND t.byLearner = 1 GROUP BY s.id ORDER BY s.id")]
    seen["double"] = c.execute("SELECT COUNT(*) FROM (SELECT sessionId, position, COUNT(*) n FROM turn GROUP BY sessionId, position HAVING n > 1)").fetchone()[0]
    seen["days"] = [list(r) for r in c.execute("SELECT profileId, epochDay, calls, speakingMs FROM day ORDER BY profileId, epochDay")]
    c.close()
    D.note(name, json.dumps({k: v for k, v in seen.items() if k != "said"}, ensure_ascii=False))
    return seen


def choices():
    """What the options remember, read from their file: a list of names and values in the format of protocol buffers."""
    b = subprocess.run(["adb", "exec-out", f"run-as {D.APP} cat files/datastore/lingo.preferences_pb"], stdout=subprocess.PIPE, timeout=60).stdout

    def number(i):
        r = s = 0
        while True:
            r |= (b[i] & 0x7F) << s
            i, s = i + 1, s + 7
            if not b[i - 1] & 0x80:
                return r, i

    def fields(i, end):
        while i < end:
            key, i = number(i)
            if key & 7 == 0:
                v, i = number(i)
                yield key >> 3, v
            else:
                n, i = number(i) if key & 7 == 2 else ({5: 4, 1: 8}[key & 7], i)
                yield key >> 3, (i, i + n)
                i += n
    out = {}
    for _, entry in fields(0, len(b)):
        name, value = None, None
        for f, v in fields(*entry):
            if f == 1:
                name = b[v[0]:v[1]].decode()
            else:
                value = next(((k, w if isinstance(w, int) else b[w[0]:w[1]].decode("utf8", "replace")) for k, w in fields(*v)), None)
        out[name] = value
    return out


def option(name):
    """Turns a switch of the options, for whoever is learning now."""
    D.tap("Hoje")
    D.tap("Perfil e opções", "Opções", wait=15)
    D.seek(name)
    D.tap(name, wait=10)
    time.sleep(1)
    D.sh("input keyevent BACK")
    time.sleep(2)


def child():
    """A second learner, younger, made in the options."""
    D.tap("Hoje")
    D.tap("Perfil e opções", "Opções", wait=15)
    D.tap("Novo", wait=15, exact=True)
    D.tap(kind="EditText", wait=30)
    D.sh("input text Leo")
    D.sh("input keyevent BACK")
    time.sleep(1)
    for t in ("Continuar", "Criança", "Continuar", "Me viro no básico", "Continuar", "Pronto"):
        D.tap(t, wait=15)
    time.sleep(4)
    return D.find("Leo") is not None


def recordings(folder):
    D.sh(f"run-as {D.APP} mkdir -p files/mic")
    for f in sorted(os.listdir(folder)):
        with open(os.path.join(folder, f), "rb") as i:
            subprocess.run(["adb", "exec-in", f"run-as {D.APP} sh -c 'cat > files/mic/{f}'"], stdin=i, timeout=60, check=True)


def call(watch, name, turns):
    D.tap("Hoje")
    for _ in range(4):
        if D.find("Atender", exact=True) is not None:
            break
        D.scroll()
    D.tap("Atender", exact=True)
    return D.talk(watch, name, turns)


def abandoned(watch):
    """Hangs up and stops the app in the same breath."""
    D.tap("Hoje")
    for _ in range(4):
        if D.find("Atender", exact=True) is not None:
            break
        D.scroll()
    base = D.used()
    D.tap("Atender", exact=True)
    end = time.time() + 300
    while D.used() - base < 3 and time.time() < end:
        time.sleep(1)
    time.sleep(6)
    D.tap("Desligar", wait=60)
    # The words are written down at once, the marks take some seconds.
    time.sleep(1.5)
    D.sh(f"am force-stop {D.APP}")
    return D.used() - base >= 3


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
    D.tap("Fechar") or D.sh("input keyevent BACK")
    time.sleep(3)
    option("Mais tempo para pensar")
    # The second call is left as soon as somebody hangs up: its marks are still to come.
    left = abandoned(watch)
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(10)
    two = child()
    D.shot("old-child")
    option("Notas em números")
    D.sh("input keyevent HOME")
    time.sleep(5)
    D.sh(f"am force-stop {D.APP}")
    before, chosen = pull("before"), choices()
    D.note("the options before:", json.dumps(chosen, ensure_ascii=False))

    print(D.adb("install", "-r", "-g", new, timeout=600).stdout.decode())
    version = D.sh(f"dumpsys package {D.APP} | grep versionName").strip()
    files = lambda c: [(f["path"], f["sha256"]) for p in json.load(open(c, encoding="utf8"))["packs"] if p["required"] for f in p["files"]]  # noqa: E731
    # Most updates bring no new models: then nothing may have to be downloaded again.
    if files(old_catalog) != files(new_catalog):
        D.put_models(new_catalog, False)
    D.adb("logcat", "-c")
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(15)
    greeted = D.find("Leo" if two else "Ana") is not None
    D.shot("new-home")
    # What the old version left open is finished now, or whenever its report is looked at.
    D.sh(f"am force-stop {D.APP}")
    after, kept = pull("after"), choices()
    D.note("the options after:", json.dumps(kept, ensure_ascii=False))
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(8)
    if two:
        # Back to the grown-up, who has the calls.
        D.tap("Hoje")
        D.tap("Perfil e opções", "Opções", wait=15)
        D.tap("Ana", wait=15)
        time.sleep(2)
        D.sh("input keyevent BACK")
        time.sleep(3)
    D.tap("Progresso", wait=20)
    time.sleep(3)
    D.shot("new-progress")
    # The first screen offers the report of the call that was left.
    D.tap("Hoje")
    offered = D.tap("Ver o relatório", "Preparar os relatórios", wait=15)
    if offered:
        time.sleep(90)
        D.shot("new-finished")
        D.tap("Fechar", wait=10) or D.sh("input keyevent BACK")
        time.sleep(2)
    again = call(watch, "new", 3)
    D.shot("new-report")
    time.sleep(20)
    D.sh(f"am force-stop {D.APP}")
    end = pull("end")
    watch.go = False
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(D.log())
    r = {
        "installed over the old one": version, "a call in the old version ended well": ended, "the person is greeted": greeted,
        "database": [before["version"], after["version"]], "database whole": after["whole"] == "ok",
        "nothing is lost": all(after[t] >= before[t] for t in TABLES) and before["profile"] == (2 if two else 1) and before["turn"] >= 6,
        "a second learner was there": two, "a call was left before its marks came": left,
        "the choices of both are the same": all(kept.get(k) == v for k, v in chosen.items()), "what was chosen before": len(chosen),
        "nothing new was turned on": not any(k == "new-voices" and v[1] or k.startswith(("qwen-", "expressive-")) and v[1] == "on" for k, v in kept.items() if v),
        "the call that was left is offered": offered, "calls before, after and in the end: number, answers, judged, counted, learned from": [before["calls"], after["calls"], end["calls"]],
        "days of each learner, before, after and in the end": [before["days"], after["days"], end["days"]], "no answer is there twice": end["double"] == 0,
        "every answer of both calls is judged in the end": all(a == b for _, a, b, *_ in end["calls"][:2]) and len(end["calls"]) >= 2,
        "names, sentences and marks are the same": all(after[k][:len(before[k])] == before[k] for k in ("names", "said", "marks", "calls", "days")),
        "a call in the new version ended well": again,
    }
    D.note(json.dumps(r, indent=1, ensure_ascii=False))
    json.dump(r, open(os.path.join(D.OUT, "update.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    good = ended and greeted and again and r["database whole"] and r["nothing is lost"] and r["names, sentences and marks are the same"] and r["the choices of both are the same"] and r["nothing new was turned on"] and r["no answer is there twice"] and r["every answer of both calls is judged in the end"] and after["version"] >= before["version"]
    D.note("THE UPDATE KEEPS EVERYTHING" if good else "SOMETHING IS WRONG WITH THE UPDATE")
    sys.exit(0 if good else 1)


if __name__ == "__main__":
    main()
