"""A nervous finger on a virtual phone: every way again and again, with double taps, back, and the app closed by force. (P2-08)

usage: python cycles.py <.apk> <models.json> <voice pack> <word list> <out> [calls=100] [lessons=100] [learners=100]

A hundred calls took a quarter of an hour, a hundred lessons fifty minutes, and a hundred changes of learner an hour and three quarters,
most of it spent on looking for a button far down in the options, which is no longer looked for.

- a lesson is opened from the first screen, one step of it is done, and it is closed; every tenth time the app is killed instead. After each
  time the database has to say: one step further, and no evidence twice.
- a call is taken, and left while it rings.
- two learners hand the phone to each other, and each finds their own lesson.

Animations are on, as on a phone nobody has changed. What the phone says about its own pictures (dumpsys gfxinfo) is written down for each
way. It is a computer that plays a phone, and draws without a graphics chip: the numbers compare versions, and say nothing about a real one.
"""
from __future__ import annotations

import json
import os
import re
import sqlite3
import subprocess
import sys
import time

import drive as D
import lesson as L

HOME = "falando hoje"


def double(n):
    """Two taps on the same place. The phone needs a moment to begin each of them, so both are asked for at once: they arrive some 50 to 200 ms apart."""
    if n is None:
        return
    x, y = D.middle(n)
    D.sh(f"input tap {x} {y} & input tap {x} {y} & wait")


def wait(*texts, exact=False, seconds=40):
    end = time.time() + seconds
    while time.time() < end:
        n = D.find(*texts, exact=exact)
        if n is not None:
            return n
        time.sleep(0.3)
    D.note("waited in vain for", texts, "and saw", [t for t, _ in L.texts() if t][:14])
    D.shot("waited-" + re.sub(r"\W+", "-", texts[0]))
    return None


def state():
    """What is written down about lessons, for each learner."""
    folder = os.path.join(D.OUT, "db")
    os.makedirs(folder, exist_ok=True)
    for f in ("lingo.db", "lingo.db-wal", "lingo.db-shm"):
        path = os.path.join(folder, f)
        if os.path.exists(path):
            os.remove(path)
        data = subprocess.run(["adb", "exec-out", f"run-as {D.APP} cat databases/{f}"], stdout=subprocess.PIPE, timeout=60).stdout
        if data and not data.startswith(b"cat:"):
            open(path, "wb").write(data)
    c = sqlite3.connect(os.path.join(folder, "lingo.db"))
    one = lambda q: c.execute(q).fetchone()[0]  # noqa: E731
    s = {
        "steps": {r[0]: r[1] for r in c.execute("SELECT id, nextStep FROM module")}, "done": one("SELECT COUNT(*) FROM module WHERE doneAt > 0"),
        "sat": one("SELECT COUNT(*) FROM session WHERE kind = 'LESSON' AND endedAt > 0"), "calls": one("SELECT COUNT(*) FROM session WHERE kind = 'CALL'"),
        "open": one("SELECT COUNT(*) FROM session WHERE kind != 'CALL' AND endedAt = 0"), "evidence": one("SELECT COUNT(*) FROM evidence"),
        "points": one("SELECT COALESCE(SUM(xp), 0) FROM day"), "learners": [r[0] for r in c.execute("SELECT name FROM profile ORDER BY id")], "whole": one("PRAGMA integrity_check"),
    }
    c.close()
    return s


def pictures(reset=False):
    """What the phone knows about the pictures it has drawn since it was asked last."""
    t = D.sh(f"dumpsys gfxinfo {D.APP}")
    r = {}
    for name, what in (("pictures", r"Total frames rendered: (\d+)"), ("late, %", r"Janky frames: \d+ \(([\d.]+)%\)"), ("half within, ms", r"50th percentile: (\d+)ms"), ("90% within, ms", r"90th percentile: (\d+)ms"),
                       ("95% within, ms", r"95th percentile: (\d+)ms"), ("99% within, ms", r"99th percentile: (\d+)ms"), ("late after a tap", r"Number High input latency: (\d+)")):
        m = re.search(what, t)
        r[name] = float(m[1]) if m else None
    if reset:
        D.sh(f"dumpsys gfxinfo {D.APP} reset")
    return r


def start():
    D.sh(f"am start -n {D.APP}/.MainActivity")
    return wait(HOME, seconds=90) is not None


def first_screen():
    """Where one thing stands in front."""
    L.home()
    D.tap("Hoje", exact=True)
    return wait(HOME) is not None


def new_lesson(who):
    """A lesson about a sound, begun from its page and left after its first step: from then on it waits on the first screen."""
    first_screen()
    D.tap("Praticar")
    if D.seek("Sons") is None or not D.tap("Sons", exact=True) or D.seek("TH") is None:
        return False
    D.tap("TH")
    if not D.tap("Começar uma aula", wait=20) or one_step(who, speak=False) is None:
        return False
    n = wait("Sair da aula")
    if n is not None:
        double(n)
    time.sleep(1)
    return first_screen() and wait("Continuar a aula", exact=True) is not None


def one_step(who, speak):
    """Does what this step asks for, with double taps. Returns what it did, or None when it did not know what to do."""
    n = wait("Pular", "Entendi", "Terminar por aqui", "Ouvir de novo", "Fechar  (+", exact=False, seconds=30)
    if n is None:
        return None
    time.sleep(0.5)
    if D.find("Entendi", exact=True) is not None:
        double(D.find("Entendi", exact=True))
        return "read"
    end = D.find("Terminar por aqui", exact=True)
    if end is not None:
        double(end)
        n = wait("Fechar  (+")
        if n is None:
            return None
        double(n)
        return "finished"
    skip = D.find("Pular", exact=True)
    if skip is None:
        # Two sentences to choose from: one is touched, and then it goes on.
        some = [n for n in D.nodes() if n.get("text") and not L.PORTUGUESE.search(n.get("text")) and n.get("text") not in ("Ouvir de novo", "Continuar")]
        if not some:
            return None
        double(some[-1])
        time.sleep(0.6)
        n = D.find("Continuar", exact=True)
        if n is None:
            return None
        double(n)
        return "chosen"
    if speak:
        if D.find("Mostrar a frase") is not None:
            D.tap("Mostrar a frase")
        what = L.sentence()
        if what:
            who.ready(what)
            D.tap("Falar", exact=True)
            n = wait("Seguir", exact=True, seconds=90)
            if n is None:
                return None
            double(n)
            return "said"
    double(skip)
    return "skipped"


def lessons(who, times):
    r = {"times": 0, "killed": 0, "did": {}, "wrong": []}
    if not new_lesson(who):
        return r | {"wrong": ["no lesson begins"]}
    before = state()
    for k in range(times):
        n = wait("Continuar a aula", exact=True)
        if n is None:
            r["wrong"].append(f"time {k}: nothing to go on with")
            break
        double(n)
        did = one_step(who, speak=k % 5 == 0)
        if did is None:
            D.shot(f"lesson-{k}")
            r["wrong"].append(f"time {k}: nothing to do here")
            break
        r["did"][did] = r["did"].get(did, 0) + 1
        # The last page only invites to a call: whoever leaves there has finished.
        time.sleep(1)
        over = did == "finished" or D.find("Ligar agora") is not None
        kill = k % 10 == 9 and not over
        if kill:
            # The next step has to be there, or nothing was written down yet and nothing may be expected.
            D.sh(f"am force-stop {D.APP}")
            r["killed"] += 1
            if not start():
                r["wrong"].append(f"time {k}: it does not begin again")
                break
        elif did != "finished":
            n = wait("Sair da aula")
            if n is not None:
                double(n)
        if wait(HOME) is None:
            r["wrong"].append(f"time {k}: the first screen does not come back")
            break
        time.sleep(1)
        now = state()
        moved = sum(now["steps"].values()) - sum(before["steps"].values())
        if over:
            good = now["done"] == before["done"] + 1 and now["sat"] == before["sat"] + 1
        else:
            good = moved == 1 and now["done"] == before["done"] and now["points"] == before["points"] and now["sat"] == before["sat"]
        good = good and now["open"] == 0 and now["whole"] == "ok" and (now["evidence"] >= before["evidence"] if did in ("said", "chosen", "finished") else now["evidence"] == before["evidence"])
        if not good:
            r["wrong"].append(f"time {k}, {did}{', killed' if kill else ''}: {before} became {now}")
        r["times"] += 1
        if over and k < times - 1:
            if not new_lesson(who):
                r["wrong"].append(f"time {k}: no other lesson begins")
                break
            now = state()
        before = now
        if k % 25 == 0:
            D.shot(f"lesson-{k}")
            D.note("lesson", k, r["did"])
    first_screen()
    return r


def calls(times):
    r = {"times": 0, "wrong": []}
    was = state()["calls"]
    D.tap("Hoje", exact=True)
    for k in range(times):
        n = wait("Atender", exact=True)
        if n is None:
            n = D.seek("Atender", times=3)
        if n is None:
            r["wrong"].append(f"time {k}: nobody calls")
            break
        double(n)
        n = wait("Desligar", exact=True, seconds=60)
        if n is None:
            r["wrong"].append(f"time {k}: it does not ring")
            break
        time.sleep(0.2 * (k % 6))
        double(n)
        if wait(HOME) is None:
            r["wrong"].append(f"time {k}: the first screen does not come back")
            break
        r["times"] += 1
    # A call that nobody took part in goes away when the app is next opened, at the latest.
    time.sleep(5)
    D.sh(f"am force-stop {D.APP}")
    start()
    time.sleep(3)
    left = state()["calls"] - was
    if left:
        r["wrong"].append(f"{left} calls that nobody took part in are written down")
    return r


def learners(times):
    """Leo comes in, with a lesson of his own; then the phone goes from hand to hand."""
    r = {"times": 0, "wrong": []}
    first_screen()
    D.tap("Perfil e opções")
    D.tap("Novo", exact=True)
    D.tap(kind="EditText", wait=30)
    D.sh("input text Leo")
    D.sh("input keyevent BACK")
    time.sleep(1)
    for t in ("você é…", "seu inglês", "gosta de falar"):
        double(wait("Continuar", exact=True))
        if wait(t) is None:
            r["wrong"].append(f"a double tap skipped the question “{t}”")
    double(wait("Pronto", exact=True))
    if wait(HOME) is None:
        return r | {"wrong": r["wrong"] + ["Leo is not there"]}
    if state()["learners"] != ["Ana", "Leo"]:
        r["wrong"].append(f"learners: {state()['learners']}")
    before = state()
    for k in range(times):
        to = ("Ana", "Leo")[k % 2]
        double(wait("Perfil e opções"))
        n = wait(to, exact=True)
        if n is None:
            r["wrong"].append(f"time {k}: no {to}")
            break
        double(n)
        time.sleep(1)
        # Who it is now is read on the first screen.
        D.sh("input keyevent BACK")
        if wait(HOME) is None or wait(to, exact=True, seconds=10) is None:
            r["wrong"].append(f"time {k}: {to} is not greeted")
            break
        # Ana left a lesson in the middle, or has just finished one. Leo did not.
        offered = D.find("Continuar a aula", exact=True) is not None
        waits = to == "Ana" and any(n > 0 for n in before["steps"].values())
        if offered != waits:
            r["wrong"].append(f"time {k}: {to} {'finds' if offered else 'does not find'} a lesson to go on with")
        r["times"] += 1
    if state() != before:
        r["wrong"].append(f"{before} became {state()}")
    return r


def main():
    apk, catalog, pack, words, D.OUT = sys.argv[1:6]
    times = {"calls": 100, "lessons": 100, "learners": 100} | {k: int(n) for k, n in (a.split("=") for a in sys.argv[6:])}
    os.makedirs(D.OUT, exist_ok=True)
    who = L.Learner(pack, words)
    print(D.adb("install", "-r", "-g", apk, timeout=600).stdout.decode())
    D.put_models(catalog, False)
    D.sh(f"run-as {D.APP} mkdir -p files/mic")
    D.sh("settings put secure show_ime_with_hard_keyboard 1")
    for s in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        D.sh(f"settings put global {s} 1")
    offline = D.airplane()
    D.adb("logcat", "-G", "8M")
    D.adb("logcat", "-c")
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
    r = {"without the internet": offline}
    for name, way in (("a call", lambda: calls(times["calls"])), ("a lesson", lambda: lessons(who, times["lessons"])), ("two learners", lambda: learners(times["learners"]))):
        pictures(reset=True)
        began = time.time()
        r[name] = way()
        r[name] |= {"minutes": round((time.time() - began) / 60, 1), "its pictures": pictures()}
        D.shot(name.replace(" ", "-"))
        D.note(name, json.dumps(r[name], ensure_ascii=False))
    r["at the end"] = state()
    r["falls"] = len(re.findall(r"FATAL EXCEPTION|ANR in " + D.APP, D.sh("logcat -d -b all | grep -E 'FATAL EXCEPTION|ANR in' | tail -5")))
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(D.log())
    json.dump(r, open(os.path.join(D.OUT, "cycles.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    good = r["falls"] == 0 and not any(r[w]["wrong"] for w in ("a call", "a lesson", "two learners")) and [r[w]["times"] for w in ("a call", "a lesson", "two learners")] == list(times.values())
    D.note("NOTHING WAS LOST OR COUNTED TWICE" if good else "SOMETHING IS WRONG", json.dumps(r, indent=1, ensure_ascii=False))
    sys.exit(0 if good else 1)


if __name__ == "__main__":
    main()
