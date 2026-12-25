"""The second judge of the sounds on a virtual phone (P1-06): does it count in the app itself, and does anything else change when it does?

usage: python beside.py <.apk> <models.json> <recordings> <out>

Two calls with the very same recordings, without the internet. The first is as the app comes; for the second the switch is on that stands on the screen of the
record. Afterwards the phone is asked for the marks of every sentence in both calls, for how long the phonetic network took, and for what was counted.
"""
from __future__ import annotations

import json
import os
import re
import sqlite3
import statistics
import subprocess
import sys
import time

import drive as D
import update as U

TURNS = 5
SWITCH = "Comparar dois juízes"


def begin(apk, catalog):
    print(D.adb("install", "-r", "-g", apk, timeout=600).stdout.decode())
    D.put_models(catalog, False)
    D.sh(f"run-as {D.APP} mkdir -p files/mic")
    D.sh("settings put secure show_ime_with_hard_keyboard 1")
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
    return offline


def call(watch, name, recordings):
    """One call with the first recordings; what the app wrote down meanwhile."""
    D.hand_over(recordings, sorted(os.listdir(recordings))[:TURNS + 1], name)
    before = len(D.log())
    D.answer_suggested()
    ended = D.talk(watch, name, TURNS)
    D.tap("Fechar", wait=20) or D.sh("input keyevent BACK")
    time.sleep(15)  # the second judge is asked after everything else, and nobody waits for it
    took = [int(ms) / float(s.replace(",", ".")) for s, ms in re.findall(r"sons: ([\d.,]+) s de fala em (\d+) ms", D.log()[before:]) if float(s.replace(",", ".")) > .5]
    return ended, took


def turn_on():
    D.tap("Hoje")
    D.tap("Perfil e opções", "Opções", wait=15)
    D.seek("Registro de falhas")
    D.tap("Registro de falhas", wait=10)
    D.seek(SWITCH)
    off = D.switch(SWITCH)
    D.tap(SWITCH, wait=10)
    time.sleep(3)
    on = D.switch(SWITCH)
    D.shot("beside-on")
    for _ in range(2):
        D.sh("input keyevent BACK")
        time.sleep(2)
    return off, on


def counted():
    """What the second judge has counted so far, as the options keep it; None before there is anything."""
    b = subprocess.run(["adb", "exec-out", f"run-as {D.APP} cat files/datastore/lingo.preferences_pb"], stdout=subprocess.PIPE, timeout=60).stdout
    m = re.search(rb'\{"counts":\{.*?\}\}', b)
    return json.loads(m[0])["counts"] if m else None


def marks(name):
    """For each call, each sentence of the learner with everything that was made of it."""
    U.pull(name)
    c = sqlite3.connect(os.path.join(D.OUT, name, "lingo.db"))
    calls = {}
    for s, text, a in c.execute("SELECT sessionId, text, assessmentJson FROM turn WHERE byLearner = 1 AND assessmentJson IS NOT NULL ORDER BY id"):
        calls.setdefault(s, {})[text] = a
    return [calls[s] for s in sorted(calls)]


def main():
    apk, catalog, recordings, D.OUT = sys.argv[1:5]
    os.makedirs(D.OUT, exist_ok=True)
    r = {"without the internet": begin(apk, catalog)}
    watch = D.Watch()
    watch.start()
    r["the first call ended well"], before = call(watch, "first", recordings)
    r["counted while it was off"] = counted()
    r["the switch before and after"] = turn_on()
    r["the second call ended well"], after = call(watch, "second", recordings)
    r["counted"] = counted()
    both = marks("end")
    first, second = both[0], both[-1]
    same = [t for t in first if t in second]
    r["sentences judged in both calls"] = len(same)
    r["with the very same marks"] = sum(first[t] == second[t] for t in same)
    # Little words said in passing are shown and not judged (InPassing.kt), and so is an "um".
    words = [w for t in same for w in json.loads(second[t]).get("words", [])]
    r["words, and those without a mark"] = [len(words), [w["word"] for w in words if w.get("score") is None]]
    r["milliseconds for a second of speech, off and on"] = [round(statistics.median(x)) if x else None for x in (before, after)]
    r["each"] = [[round(v) for v in x] for x in (before, after)]
    r["falls"] = len(re.findall(r"FATAL EXCEPTION", D.sh("logcat -d -b all | grep 'FATAL EXCEPTION'")))
    watch.go = False
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(D.log())
    D.note(json.dumps(r, indent=1, ensure_ascii=False))
    json.dump(r, open(os.path.join(D.OUT, "beside.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    n = sum(map(sum, (r["counted"] or {}).values()))
    good = len(both) == 2 and same and r["with the very same marks"] == len(same) and n > 0 and r["counted while it was off"] is None and r["falls"] == 0
    D.note(f"THE SECOND JUDGE COUNTS ({n} sounds) AND CHANGES NOTHING" if good else "SOMETHING IS WRONG WITH THE SECOND JUDGE")
    sys.exit(0 if good else 1)


if __name__ == "__main__":
    main()
