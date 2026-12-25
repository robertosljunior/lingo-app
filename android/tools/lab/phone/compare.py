"""Is the new version as quick as the one before, and does it take as little memory? (V05-03, V05-39)

usage: python compare.py <0.4 .apk> <its models.json> <0.5 .apk> <its models.json> <folder with recordings> <out> [turns]

One virtual phone, one after the other: before, after, after with the new voices, and the same backwards, so that a machine that
gets slower with time hurts everybody alike. Each time the app is installed anew with nothing but what it needs, started cold five
times, and used for two guided calls with the same person, the same scene and the same recordings, without the internet.

An emulator is not a phone: what is compared are two versions on the same machine, and nothing else.
"""
from __future__ import annotations

import json
import os
import re
import sys
import time

import drive as D


def profile():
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


def clock(line):
    m = re.match(r"\d\d-\d\d (\d\d):(\d\d):(\d\d)\.(\d+)", line)
    return ((int(m[1]) * 60 + int(m[2])) * 60 + int(m[3])) * 1000 + int(m[4]) if m else None


def waits(text):
    """From the end of each answer to the first word of the other, by the clock of the phone."""
    out, asked = [], None
    for line in text.splitlines():
        if "ligação: THINKING" in line:
            asked = clock(line)
        elif "ligação: SPEAKING" in line and asked is not None:
            out.append(clock(line) - asked)
            asked = None
        elif "ligação: " in line and "LISTENING" not in line:
            asked = None
    return out


def at(values, share):
    v = sorted(values)
    return v[min(len(v) - 1, int(len(v) * share))] if v else None


def ring():
    """Tom, in the café, and nobody else: another person has another voice, and another voice another speed. True when he calls."""
    for _ in range(3):
        # From the beginning each time: a list that was scrolled hides the people above it.
        D.sh(f"am force-stop {D.APP}")
        time.sleep(3)
        D.sh(f"am start -n {D.APP}/.MainActivity")
        time.sleep(10)
        D.tap("Conversar", wait=30)
        if not D.tap("Tom", wait=10, exact=True) or D.seek("No café", times=50) is None:
            continue
        D.tap("No café", wait=10)
        # A scene may be shown before anybody rings.
        if D.find("Ligar agora") is not None:
            D.tap("Ligar agora", wait=5)
        time.sleep(4)
        called = re.findall(r"ligação: (\S+) com (\S+),", D.log())
        if called and called[-1][1] == "tom" and "caf" in called[-1][0]:
            return True
        D.note("somebody else called")
        D.tap("Desligar", wait=8)
        time.sleep(4)
    return False


def arm(name, apk, catalog, mic, turns, voices):
    D.OUT = os.path.join(ROOT, name)
    os.makedirs(D.OUT, exist_ok=True)
    D.adb("uninstall", D.APP)
    print(D.adb("install", "-g", apk, timeout=600).stdout.decode())
    sys.argv = ["drive.py"] + (["--new-voices"] if voices else [])
    D.put_models(catalog, False)
    D.sh(f"run-as {D.APP} mkdir -p files/mic")
    D.adb("logcat", "-G", "8M")
    D.adb("logcat", "-c")
    watch = D.Watch()
    watch.start()
    profile()
    if voices:
        D.note(json.dumps(D.new_voices(), ensure_ascii=False))
    starts = []
    for _ in range(5):
        D.sh(f"am force-stop {D.APP}")
        time.sleep(3)
        m = re.search(r"TotalTime: (\d+)", D.sh(f"am start -W -n {D.APP}/.MainActivity"))
        starts.append(int(m[1]) if m else None)
        time.sleep(4)
    ended = []
    some = sorted(os.listdir(mic))
    for k in range(2):
        D.hand_over(mic, some[k * turns:(k + 1) * turns], f"call{k}")
        before = D.used()
        if not ring():
            ended.append(False)
            continue
        # A call in which nobody spoke has not ended well, whatever the screen says.
        ended.append(D.talk(watch, f"call{k}", turns) and D.used() - before >= turns)
        D.tap("Fechar") or D.sh("input keyevent BACK")
        time.sleep(3)
    watch.go = False
    text = D.log()
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(text)
    rows = [r for r in watch.rows if r["stage"].startswith("call")]
    talking, judging = [r for r in rows if "report" not in r["stage"]], [r for r in rows if "report" in r["stage"]]
    top = lambda some, k: max((r[k] for r in some), default=None)  # noqa: E731
    marks = [int(b) / max(1, int(a)) for a, b in re.findall(r"notas prontas: (\d+) falas em (\d+) ms", text)]
    r = {"arm": name.split("-")[1], "ended": ended, "cold starts, ms": starts, "waits, ms": waits(text), "its own while talking, MB": top(talking, "own"), "its own while judging, MB": top(judging, "own"), "resident, MB": top(rows, "resident"),
         "judging one answer, ms": marks, "who spoke": D.who_spoke(), "apk, MB": round(os.path.getsize(apk) / 1e6, 1), "models, MB": round(int((D.sh(f"run-as {D.APP} du -sk files/models").split() or ["0"])[0]) / 1000)}
    D.note(json.dumps(r, ensure_ascii=False))
    json.dump(r, open(os.path.join(D.OUT, "arm.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    return r


def table(rows):
    arms = list(dict.fromkeys(r["arm"] for r in rows))
    of = {a: [r for r in rows if r["arm"] == a] for a in arms}
    both = lambda a, k: [v for r in of[a] for v in r[k] if v is not None]  # noqa: E731
    print("| Medida | " + " | ".join(arms) + " |\n|---|" + "---|" * len(arms))
    line = lambda t, f: print(f"| {t} | " + " | ".join(str(f(a)) for a in arms) + " |")  # noqa: E731
    line("Partida fria, metade e pior, ms", lambda a: f"{at(both(a, 'cold starts, ms'), .5)}, {at(both(a, 'cold starts, ms'), 1)}")
    line("Espera pela resposta, metade e 95%, ms (quantas)", lambda a: f"{at(both(a, 'waits, ms'), .5)}, {at(both(a, 'waits, ms'), .95)} ({len(both(a, 'waits, ms'))})")
    line("Memória só do app falando, cada vez, MB", lambda a: ", ".join(str(r["its own while talking, MB"]) for r in of[a]))
    line("Memória só do app dando notas, cada vez, MB", lambda a: ", ".join(str(r["its own while judging, MB"]) for r in of[a]))
    line("Nota de uma fala, ms", lambda a: ", ".join(f"{v:.0f}" for v in both(a, "judging one answer, ms")))
    line("APK, MB", lambda a: of[a][0]["apk, MB"])
    line("Modelos no celular, MB", lambda a: of[a][0]["models, MB"])
    line("Ligações que terminaram bem", lambda a: f"{sum(sum(map(bool, r['ended'])) for r in of[a])} de {sum(len(r['ended']) for r in of[a])}")
    a, b = arms[0], arms[1]
    slower = at(both(b, "waits, ms"), .95) / at(both(a, "waits, ms"), .95) - 1
    larger = max(r["its own while talking, MB"] for r in of[b]) / max(r["its own while talking, MB"] for r in of[a]) - 1
    print(f"\n{b} contra {a}: 95% das esperas {slower:+.0%}, pico de memória {larger:+.0%}. O limite é +10% (V05-02).")


if __name__ == "__main__":
    old, old_catalog, new, new_catalog, mic, ROOT = sys.argv[1:7]
    many = int(sys.argv[7]) if len(sys.argv) > 7 else 6
    os.makedirs(ROOT, exist_ok=True)
    D.OUT = ROOT
    D.sh("settings put secure show_ime_with_hard_keyboard 1")
    D.airplane()
    order = [("0.4", old, old_catalog, False), ("0.5", new, new_catalog, False), ("0.5 com vozes novas", new, new_catalog, True)]
    done = [arm(f"{k}-{n}", a, c, mic, many, v) for k, (n, a, c, v) in enumerate(order + order[::-1])]
    json.dump(done, open(os.path.join(ROOT, "compare.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    table(done)
