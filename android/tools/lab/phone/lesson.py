"""Two lessons and the review of the next day, on a virtual phone and without the internet. (V05-13, V05-18, V05-39)

usage: python lesson.py <.apk> <models.json> <voice pack> <word list> <out> [--new-voices]

The learner of this lab is a voice (learner.py) that reads what the phone shows: the sentence of each step is taken from the screen, said,
and handed to the app as if it came from the microphone. So the whole way is walked: the app says the example, listens, judges, shows what
it heard, lets a word be touched and heard, writes its lesson down, and brings back the next day what it promised.

It says whether the way holds, and nothing about whether anybody learns from it.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import time

import drive as D
import learner
import update as U

# Who has to say something of their own says this.
OWN = "I usually do it in the morning, with my family."
PORTUGUESE = re.compile(r"[ãõçáéíóúâêô]|\b(que|uma?|você|frases?|ouça|toque|depois|com|sua?|não|mais|para|agora|aula)\b", re.I)


def texts():
    return [(n.get("text") or "", n.get("content-desc") or "") for n in D.nodes()]


def plain(t):
    """A sentence as it is written, without arcs, bars and the capitals that show a strong syllable."""
    return re.sub(r"\s+", " ", re.sub(r"[‿|]", " ", t)).strip()


def sentence():
    """What the learner has to say at this step, or None when it is to be remembered."""
    seen = texts()
    # What is drawn with arcs and colours is described in plain words for whoever cannot see it.
    described = [re.split(r" (?:Ligue as palavras|A palavra mais forte)", d)[0] for t, d in seen if t and d and d != t and " " in d]
    described = [d for d in described if not PORTUGUESE.search(d)]
    if described:
        return max(described, key=len)
    row = next((t for t, _ in seen if "   " in t), None)
    if row:
        return ", ".join(w.lower() for w in re.split(r"\s{3,}", row)) + "."
    gap = next((t for t, _ in seen if "__" in t), None)
    if gap:
        return plain(re.sub(r"_+", " ", gap.split("  ")[0]))
    english = [t for t, _ in seen if " " in t and not PORTUGUESE.search(t) and re.search(r"[a-z]", t)]
    # "on your mouth" is a piece of a sentence, and has no capital.
    left = [t for t in english if re.match(r"[A-Z“\"]", t)] or [t for t in english if re.fullmatch(r"[a-z' ]+", t)]
    return plain(max(left, key=len)) if left else None


class Learner:
    def __init__(self, pack, words):
        self.tts = learner.voice(pack, words)
        self.said = 0

    def ready(self, text):
        """The next thing the app hears."""
        self.said += 1
        path = os.path.join(D.OUT, "say.wav")
        long = learner.say(self.tts, text, path)
        D.sh(f"run-as {D.APP} sh -c 'rm -f files/mic/*'")
        with open(path, "rb") as i:
            subprocess.run(["adb", "exec-in", f"run-as {D.APP} sh -c 'cat > files/mic/{self.said:03d}.wav'"], stdin=i, timeout=60, check=True)
        return long


def spoken():
    """How many sentences the app has said to their end since it was opened, and how many it could not."""
    lines = re.findall(r"voz: pedida (\w+), falou (\w+).*?, (Whole|Stopped|Failed)", D.log())
    return sum(l[2] == "Whole" for l in lines), sum(l[2] == "Failed" for l in lines)


def hear(*buttons):
    """Presses a button that makes the app say something, and waits for the end of it."""
    before = spoken()[0]
    if not D.tap(*buttons, wait=6):
        return False
    end = time.time() + 40
    while time.time() < end and spoken()[0] <= before:
        time.sleep(1)
    time.sleep(3)
    return spoken()[0] > before


def steps(who, name, most=30, badly=()):
    """Goes through a lesson or a review as somebody who does what the screen asks for. @param badly which sentences come out wrong, by their number"""
    r = {"steps": 0, "said": 0, "judged": 0, "the example was heard": 0, "a word was heard again": 0, "stuck": None}
    for k in range(most):
        here = [t for t, _ in texts()]
        if any(t.startswith("Fechar") for t in here):
            D.shot(f"{name}-end")
            r["ended"] = True
            return r
        r["steps"] += 1
        if k < 4 or k % 5 == 0:
            D.shot(f"{name}-{k}")
        if D.find("Entendi", exact=True) is not None:
            r["the example was heard"] += hear("Ouvir", "Na frase")
            D.tap("Entendi", exact=True)
        elif D.find("Ouvir de novo") is not None and D.find("Falar", exact=True) is None:
            # Two sentences, one of which was heard.
            r["the example was heard"] += hear("Ouvir de novo")
            some = [n for n in D.nodes() if (n.get("text") or "") and not PORTUGUESE.search(n.get("text")) and n.get("text") not in ("Ouvir de novo", "Continuar")]
            if some:
                D.sh("input tap %d %d" % D.middle(some[-1]))
                time.sleep(2)
            D.tap("Continuar")
        elif D.find("Falar", exact=True) is not None:
            free = D.find("Responda com as suas palavras") is not None
            if D.find("Mostrar a frase") is not None:
                D.tap("Mostrar a frase")
            elif D.find("Ouvir") is not None:
                r["the example was heard"] += hear("Ouvir")
            what = OWN if free else sentence()
            if what is None:
                D.note(name, "step", k, "shows nothing to say:", here[:12])
                D.shot(f"{name}-{k}-nothing")
                D.tap("Pular", "Seguir", exact=True)
                continue
            r["said"] += 1
            words = what.split()
            # Half of it, and then something else: that comes back another day.
            who.ready(" ".join(words[:max(3, len(words) * 6 // 10)]) + " some green bananas." if r["said"] in badly and not free else what)
            D.tap("Falar", exact=True)
            told = D.until("Seguir", "Não consegui", "Não ouvi", wait=120)
            if told is None:
                r["stuck"] = f"step {k}: no answer to “{what}”"
                return r
            r["judged"] += D.find("Seguir", exact=True) is not None
            if r["said"] in (1, 2):
                D.shot(f"{name}-{k}-judged")
                # A word of it is touched, and heard by itself.
                word = next((n for n in D.nodes() if n.get("clickable") == "true" and re.fullmatch(r"[A-Za-z']{3,}[.,!?]?", n.get("text") or "")), None)
                if word is not None:
                    D.sh("input tap %d %d" % D.middle(word))
                    time.sleep(1.5)
                    r["a word was heard again"] += hear("Só a palavra", "Ouvir a palavra", "Na frase")
                    D.shot(f"{name}-{k}-word")
            D.tap("Seguir", "Pular", exact=True)
        elif D.find("Ligar agora") is not None:
            # The little call at the end belongs to the calls, which are tried elsewhere.
            D.shot(f"{name}-call")
            D.tap("Terminar por aqui", wait=5)
        else:
            D.note(name, "step", k, "is unknown:", here[:20])
            D.shot(f"{name}-{k}-unknown")
            r["stuck"] = f"step {k}"
            return r
        time.sleep(1.5)
    r["stuck"] = "it does not end"
    return r


def home():
    """Back to where the tabs are: a lesson is closed on the page of its skill."""
    for _ in range(5):
        if D.find("Praticar") is not None and D.find("Progresso") is not None:
            return
        D.sh("input keyevent BACK")
        time.sleep(2)


def lesson(who, area, skill, name, badly=()):
    home()
    D.tap("Praticar")
    if D.seek(area) is None:
        return {"stuck": f"no {area}"}
    D.tap(area, exact=True)
    if D.seek(skill) is None:
        return {"stuck": f"no {skill}"}
    D.tap(skill)
    if not D.tap("Começar uma aula", wait=15):
        return {"stuck": "it does not begin"}
    time.sleep(6)
    r = steps(who, name, badly=badly)
    D.tap("Fechar", wait=20)
    time.sleep(3)
    return r


def tomorrow():
    """A day goes by. Only a phone of the lab lets somebody turn its clock."""
    D.adb("root")
    time.sleep(5)
    D.adb("wait-for-device")
    D.sh("settings put global auto_time 0")
    now = int(D.sh("date +%s").strip())
    D.sh(f"date @{now + 86400}")
    D.adb("unroot")
    time.sleep(5)
    D.adb("wait-for-device")
    return D.sh("date").strip()


def main():
    apk, catalog, pack, words, D.OUT = sys.argv[1:6]
    voices = "--new-voices" in sys.argv
    os.makedirs(D.OUT, exist_ok=True)
    who = Learner(pack, words)
    print(D.adb("install", "-r", "-g", apk, timeout=600).stdout.decode())
    D.put_models(catalog, False)
    D.sh(f"run-as {D.APP} mkdir -p files/mic")
    D.sh("settings put secure show_ime_with_hard_keyboard 1")
    offline = D.airplane()
    D.adb("logcat", "-G", "8M")
    D.adb("logcat", "-c")
    watch = D.Watch()
    watch.start()
    watch.stage = "profile"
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
    r = {"without the internet": offline, **(D.new_voices() if voices else {})}
    watch.stage = "lesson"
    r["a lesson about the strong syllable"] = lesson(who, "Ritmo", "Sílaba forte", "strong")
    r["a lesson about a sound"] = lesson(who, "Sons", "TH", "sound", badly=(2, 3, 4))
    D.sh(f"am force-stop {D.APP}")
    today = U.pull("today")
    r["it is"] = tomorrow()
    D.sh(f"am start -n {D.APP}/.MainActivity")
    time.sleep(10)
    watch.stage = "review"
    home()
    D.tap("Praticar", wait=60)
    due = D.look("Dizer de novo") is not None
    # A sentence said badly may be mended in the lesson itself, piece by piece. Only what the lesson wrote down has to come back.
    r["sentences that were promised"] = today["review"]
    r["what was promised is there the next day"] = due == (today["review"] > 0)
    if due:
        D.tap("Dizer de novo")
        time.sleep(5)
        r["the review"] = steps(who, "review")
        D.tap("Fechar", wait=20)
        time.sleep(3)
    home()
    D.tap("Progresso", wait=10)
    time.sleep(2)
    D.shot("progress")
    D.sh(f"am force-stop {D.APP}")
    end = U.pull("end")
    watch.go = False
    open(os.path.join(D.OUT, "app.log"), "w", encoding="utf8").write(D.log())
    top = lambda s: max((q["own"] for q in watch.rows if q["stage"] == s), default=None)  # noqa: E731
    r |= {"sessions, evidence, reviews: that day and the next": [[x["session"], x["evidence"], x["review"]] for x in (today, end)], "marks": end["marks"], "who spoke": D.who_spoke(),
          "said to the end, failed": spoken(), "its own at most, MB": {s: top(s) for s in ("lesson", "review")}, "falls": len(re.findall(r"FATAL EXCEPTION|ANR in " + D.APP, D.sh("logcat -d -b all | grep -E 'FATAL EXCEPTION|ANR in' | tail -5")))}
    D.note(json.dumps(r, indent=1, ensure_ascii=False))
    json.dump(r, open(os.path.join(D.OUT, "lesson.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    # What was said badly is judged as well, and is what comes back.
    parts = [r["a lesson about the strong syllable"], r["a lesson about a sound"], *([r["the review"]] if due else [])]
    good = offline and r["falls"] == 0 and all(p.get("ended") and p["judged"] == p["said"] > 0 for p in parts) and r["what was promised is there the next day"] and end["session"] >= today["session"] + due >= 2
    D.note("LESSONS AND REVIEWS HOLD" if good else "SOMETHING IS WRONG WITH THE LESSONS")
    sys.exit(0 if good else 1)


if __name__ == "__main__":
    main()
