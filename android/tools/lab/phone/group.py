"""A group that talks to each other, on a virtual phone (P3-16): does it hold in the app itself, with its voices, its microphone and its loudspeaker?

usage: python group.py <.apk> <models.json> <voice pack> <word list> <out> <somebody> [--new-voices]

One scene, six times, without the internet: as it is written; with everything of "Ligação em grupo" turned on; taken up again from there; refused; brought
back to normal in the middle; and cut into with a finger before anybody has asked anything. [somebody] plays this scene with one other person only, so the same two are there each time. The learner is a voice
of the lab and says the same sentences. What is read afterwards: what everybody said (the database of the app), how long the learner waited, how many signs
found their pause and were heard, who spoke in which mood, memory, and falls. An emulator is no phone: nobody hears anything here.
"""
from __future__ import annotations

import json
import os
import re
import sqlite3
import sys
import time

import drive as D
import learner as L
import update as U

SCENE = "Quatro dias livres"
YES = ["Yes, the lake is perfect for me.", "I can leave on Friday morning.", "I can bring some games and some music.", "I like reading when it rains.", "I want to sit by the water."]
NO = ["No, I would rather stay at home this time.", "From Friday, I think.", "I can cook something for all of us.", "I like reading a good book.", "A quiet morning."]
AGAIN = ["Yes, that is still right for me.", *YES[1:]]
CHOICES = ("Conversam entre si", "Sons de quem escuta", "Entrar antes da hora", "Voz com emoção", "Continuar de onde pararam")
CAST = ("Olivia", "Tom", "Grace", "Marcus", "Priya", "Sofia", "Mei", "Aoife", "Isla", "Dorothy", "Arjun", "Leila", "Elena", "Lindiwe", "Amina")
TURNS = 4
# Of the report, and not of the call: the goals stand on both.
REPORT = ("Que conversa", "Ritmo e melodia", "O que você disse")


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


def sideways(y, text, times=14):
    """Pulls the row at height [y] to the left until [text] is there."""
    w = int(re.findall(r"(\d+)x(\d+)", D.sh("wm size"))[-1][0])
    for _ in range(times):
        n = next((n for n in D.nodes() if n.get("text") == text), None)
        if n is not None:
            return n
        D.sh(f"input swipe {w * 8 // 10} {y} {w * 3 // 10} {y} 300")
        time.sleep(1)
    return None


def ring(who):
    """The scene, with [who] in it. The app is opened anew: it remembers whom somebody has chosen, and a second tap would take that back."""
    D.sh(f"am force-stop {D.APP}")
    time.sleep(2)
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(12)
    D.tap("Conversar", wait=90)
    time.sleep(2)
    for _ in range(3):
        D.scroll(up=True)
    first = next((n for n in D.nodes() if n.get("text") in CAST), None)
    n = sideways(D.middle(first)[1] if first is not None else 260, who)
    if n is None:
        D.note("nobody is called", who)
        return False
    D.sh("input tap %d %d" % D.middle(n))
    time.sleep(2)
    # The same words stand over a row of cards further up: the one that can be tapped is the choice.
    for _ in range(12):
        chip = next((n for n in D.nodes() if n.get("clickable") == "true" and {c.get("text") for c in n.iter("node")} - {"", None} == {"Em grupo"} and D.middle(n)[1] < 1050), None)
        if chip is not None:
            break
        D.sh("input swipe 270 800 270 560 300")
        time.sleep(1)
    else:
        D.note("no choice of groups")
        D.shot("lost-groups")
        return False
    D.sh("input tap %d %d" % D.middle(chip))
    time.sleep(2)
    return D.seek(SCENE) is not None and D.tap(SCENE, wait=10)


def cut_in(seen):
    """A finger on the screen while the first line is being said."""
    def f(before):
        end = time.time() + 120
        while time.time() < end and D.phases(D.log()[before:])[-1:] != ["SPEAKING"]:
            time.sleep(.3)
        bar = D.find("Toque para entrar", "Toque para interromper")
        if bar is not None:
            D.sh("input tap %d %d" % D.middle(bar))
            time.sleep(1)
        seen["the finger came in while they spoke"] = "toque durante SPEAKING" in D.log()[before:]
    return f


def call(watch, name, who, tts, said, at=None, first=None):
    """One call; what the record of the app says about it."""
    os.makedirs("said", exist_ok=True)
    files = [f"{name}-{k}.wav" for k in range(len(said))]
    for f, t in zip(files, said):
        L.say(tts, t, os.path.join("said", f))
    D.hand_over("said", files, name)
    before, base = len(D.log()), D.used()
    if not ring(who):
        return {"ended well": False}
    pid = D.sh(f"pidof {D.APP}").strip()
    watch.stage = name
    if first is not None:
        first(before)
    seen, last = 0, time.time()
    while seen < TURNS and time.time() - last < 300:
        if "a ligação falhou" in D.log()[before:]:
            D.note(name, "THE CALL FELL:", re.findall(r"a ligação falhou: (.*)", D.log()[before:])[:1])
            D.shot(f"{name}-fell")
            D.tap("Voltar", wait=20)
            return {"ended well": False}
        n = D.used() - base
        if n > seen:
            seen, last = n, time.time()
            D.note(name, "turn", n)
            if n == 2:
                D.shot(f"{name}-2")
                if at is not None:
                    at()
        time.sleep(2)
    time.sleep(25)
    D.shot(f"{name}-end")
    # Whoever has answered everything is said goodbye to, and then there is nothing left to end.
    if D.find(*REPORT) is None:
        D.tap("Desligar", wait=60)
    watch.stage = name + ", report"
    end = time.time() + 600
    while time.time() < end and D.find(*REPORT) is None:
        time.sleep(4)
    while time.time() < end and D.find("falas avaliadas", "fala avaliada") is not None:
        time.sleep(3)
    D.shot(f"{name}-report")
    same = D.sh(f"pidof {D.APP}").strip() == pid
    D.tap("Fechar", wait=10) or D.sh("input keyevent BACK")
    time.sleep(3)
    now = D.log()[before:]
    r = {"ended well": seen >= TURNS and same}
    r["waits"] = (re.findall(r"espera pela resposta: (.*)", now) or [None])[-1]
    r["lively"] = (re.findall(r"conversa viva: (.*)", now) or [None])[-1]
    r["clock"] = re.findall(r"(relógio.*)", now)
    lines = re.findall(r"voz: pedida (\w+), falou (\w+)(?: \((\w+)\))?, (nova|guardada), .*? ms, (\w+(?:\([^)]*\))?)(?:, ([A-Z]+))?\s*$", now, re.M)
    r["voices"] = {k: [" ".join(x for x in (q[1], q[2], q[5]) if x) for q in lines].count(k) for k in dict.fromkeys(" ".join(x for x in (q[1], q[2], q[5]) if x) for q in lines)}
    return r


def turn_on():
    D.tap("Hoje")
    D.tap("Perfil e opções", "Opções", wait=15)
    on = {}
    for c in CHOICES:
        D.seek(c)
        was = D.switch(c)
        D.tap(c, wait=10)
        time.sleep(2)
        on[c] = (was, D.switch(c))
    D.shot("options")
    D.sh("input keyevent BACK")
    time.sleep(2)
    return on


def back_to_normal(seen):
    def f():
        seen["the button was there"] = D.tap("Modo normal", wait=15)
        time.sleep(3)
        seen["and is gone"] = D.find("Modo normal", exact=True) is None
        D.shot("normal-after")
    return f


def talks():
    """Everything that was said in each call, in order."""
    U.pull("end")
    c = sqlite3.connect(os.path.join(D.OUT, "end", "lingo.db"))
    out = {}
    for s, mine, text in c.execute("SELECT sessionId, byLearner, text FROM turn ORDER BY sessionId, position, id"):
        out.setdefault(s, []).append(("Ana: " if mine else "") + text)
    return [out[s] for s in sorted(out)]


def main():
    apk, catalog, pack, words, D.OUT, who = sys.argv[1:7]
    os.makedirs(D.OUT, exist_ok=True)
    tts = L.voice(pack, words)
    r = {"without the internet": begin(apk, catalog)}
    if "--new-voices" in sys.argv:
        r.update(D.new_voices())
    watch = D.Watch()
    watch.start()
    r["written"] = call(watch, "written", who, tts, YES)
    r["choices, before and after"] = turn_on()
    r["lively"] = call(watch, "lively", who, tts, YES)
    r["again"] = call(watch, "again", who, tts, AGAIN)
    r["refused"] = call(watch, "refused", who, tts, ["No, I want to change it.", *NO])
    normal = {}
    r["normal"] = call(watch, "normal", who, tts, ["Yes, that is still right for me.", *NO[1:]], at=back_to_normal(normal))
    r["back to normal"] = {**normal, "the record says so": "a conversa volta ao modo normal" in D.log()}
    cut = {}
    r["cut"] = call(watch, "cut", who, tts, ["Hello everybody, I am very happy to see you.", "Yes, that is still right for me.", *NO[1:]], first=cut_in(cut))
    watch.go = False
    said = talks()
    names = ("written", "lively", "again", "refused", "normal", "cut")
    with open(os.path.join(D.OUT, "talks.txt"), "w", encoding="utf8") as f:
        for n, t in zip(names, said):
            f.write(f"## {n}\n" + "\n".join(t) + "\n\n")
    print(open(os.path.join(D.OUT, "talks.txt"), encoding="utf8").read())
    r["its own memory at most, MB"] = {s: max(q["own"] for q in watch.rows if q["stage"] == s) for s in dict.fromkeys(q["stage"] for q in watch.rows)}
    r["processes"] = len(watch.pids)
    r["falls"] = len(re.findall(r"FATAL EXCEPTION", D.sh("logcat -d -b all | grep 'FATAL EXCEPTION'")))
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(D.log())
    json.dump(r, open(os.path.join(D.OUT, "group.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    D.note(json.dumps(r, indent=1, ensure_ascii=False))
    wrong = [n for n in names if not r[n]["ended well"]]
    if r["written"].get("lively"):
        wrong.append("a scene that nobody asked to be lively was")
    wrong += [f"{n} was not lively" for n in ("lively", "again", "refused") if not r[n].get("lively")]
    if len(said) != len(names):
        wrong.append(f"{len(said)} calls are kept")
    else:
        if "still right" not in "\n".join(said[2]):
            wrong.append("nobody remembered what was decided")
        # What the learner said aloud went through the ear of the app, and they go on with it. The second call is asked "Still on Friday?" in the third.
        for n, t in zip(names, said):
            if n in ("written", "lively", "again", "refused") and not any(re.search(r"\bon Friday\b", x) for x in "\n".join(t[3:]).split("\n") if not x.startswith("Ana: ")):
                wrong.append(f"nobody took up the day in the call {n}")
        # Refused in the fourth call, and still refused in the fifth.
        for n, t in (("refused", "\n".join(said[3]).split("at home", 1)[-1]), ("remembered", "\n".join(said[4]).split("still right for me", 1)[-1])):
            if re.search(r"(?<!no )\b(lake|cabin|train)\b", t, re.I):
                wrong.append(f"they went on with what was {n}")
        # Whoever cut in has heard one line, and no question. What was left is said behind their words.
        r["cut in"] = {**cut, "before the question": "still right" not in said[5][0], "which came then": "still right" in "\n".join(said[5][1:3]) and "\n".join(said[5]).count("Is that still right") == 1}
        if not all(r["cut in"].values()):
            wrong.append(f"cutting in: {r['cut in']}")
        json.dump(r, open(os.path.join(D.OUT, "group.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    if not all(r["back to normal"].values()):
        wrong.append("there was no way back to the plain talk")
    if r["falls"] or r["processes"] > 1 + len(names):
        wrong.append("the app fell")
    D.note("SOMETHING IS WRONG WITH THE GROUP: " + "; ".join(wrong) if wrong else "THE GROUP TALKS, REMEMBERS, TAKES A NO, GOES BACK TO NORMAL AND SAYS WHAT NOBODY HAS HEARD")
    sys.exit(1 if wrong else 0)


if __name__ == "__main__":
    main()
