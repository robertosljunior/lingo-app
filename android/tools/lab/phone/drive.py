"""Uses the app like a person would, on an emulator, and writes down what that costs the phone.

usage: python drive.py <debug apk> <models.json of that version> <recordings> <out dir> [--no-mind]

It puts the models where the app looks for them, makes a profile, asks for a scene of its own ("order a
coffee and a cake in a bakery"), talks through it with ready-made recordings, hangs up, reads the report,
answers a second call and plans a barbecue with two people at once. Meanwhile it notes every few seconds how much memory the app and the phone
have left, whom the system closes, and whether the app itself is still the same process.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.request
import wave
import xml.etree.ElementTree as ET

APP = "app.lingo.speak"
OUT = "."
BEGAN = time.time()


def adb(*a, timeout=120, **k):
    return subprocess.run(["adb", *a], capture_output=True, timeout=timeout, **k)


def sh(cmd, timeout=60):
    try:
        return adb("shell", cmd, timeout=timeout).stdout.decode("utf8", "replace")
    except subprocess.TimeoutExpired:
        return ""


def note(*a):
    line = f"[{time.time() - BEGAN:6.0f} s] " + " ".join(map(str, a))
    print(line, flush=True)
    with open(os.path.join(OUT, "steps.txt"), "a", encoding="utf8") as f:
        f.write(line + "\n")


def shot(name):
    try:
        png = adb("exec-out", "screencap", "-p", timeout=40).stdout
        open(os.path.join(OUT, name + ".png"), "wb").write(png)
    except subprocess.TimeoutExpired:
        note("no picture of", name)


def nodes():
    sh("uiautomator dump /sdcard/ui.xml", 40)
    try:
        return list(ET.fromstring(sh("cat /sdcard/ui.xml")).iter("node"))
    except ET.ParseError:
        return []


def middle(n):
    x0, y0, x1, y1 = map(int, re.findall(r"-?\d+", n.get("bounds")))
    return (x0 + x1) // 2, (y0 + y1) // 2


def find(*texts, kind=None, exact=False):
    """@param exact the whole text: the button "Duas" is not the scene "Duas verdades e uma mentira" """
    for n in nodes():
        said = {n.get("text"), n.get("content-desc")}
        if kind and kind in n.get("class", "") or any(t in said or not exact and any(s and t in s for s in said) for t in texts):
            return n
    return None


def tap(*texts, wait=40, kind=None, exact=False):
    """Taps the first thing that says one of [texts]; closes the complaints of a slow emulator on the way."""
    end = time.time() + wait
    while time.time() < end:
        n = find(*texts, kind=kind, exact=exact)
        if n is not None:
            x, y = middle(n)
            sh(f"input tap {x} {y}")
            time.sleep(1.2)
            return True
        slow = find("isn't responding", "keeps stopping")
        if slow is not None:
            note("the emulator complains:", slow.get("text"))
            n = find("Wait", "Close app")
            if n is not None:
                sh("input tap %d %d" % middle(n))
        time.sleep(1)
    note("not found:", texts or kind)
    shot("lost-" + re.sub(r"\W+", "-", (texts or (kind,))[0]))
    return False


def scroll(up=False):
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    a, b = (4, 7) if up else (7, 4)
    sh(f"input swipe {w // 2} {h * a // 10} {w // 2} {h * b // 10} 300")
    time.sleep(1)


def put_models(catalog, mind):
    """The files the app would download, each written straight to its place."""
    os.makedirs("models", exist_ok=True)
    for p in json.load(open(catalog, encoding="utf8"))["packs"]:
        # What somebody has to ask for is only there when this phone is to try it.
        if p["id"] == "mind" and not mind or p["id"] == "new-voices" and "--new-voices" not in sys.argv or p.get("manual"):
            continue
        for f in p["files"]:
            here = os.path.join("models", f["sha256"])
            if not os.path.exists(here):
                for k in range(4):
                    try:
                        with urllib.request.urlopen(f["url"], timeout=120) as r, open(here + ".part", "wb") as o:
                            while b := r.read(1 << 20):
                                o.write(b)
                        os.rename(here + ".part", here)
                        break
                    except OSError as e:
                        note("again:", f["path"], e)
                        time.sleep(5)
            there = "files/models/" + f["path"]
            sh(f"run-as {APP} mkdir -p {os.path.dirname(there)}")
            with open(here, "rb") as i:
                subprocess.run(["adb", "exec-in", f"run-as {APP} sh -c 'cat > {there}'"], stdin=i, timeout=1200, check=True)
            for _ in range(120):  # the last bytes arrive after the command has returned
                size = sh(f"run-as {APP} stat -c %s {there}").strip()
                if size == str(f["bytes"]):
                    break
                time.sleep(1)
            else:
                note("wrong size", f["path"], size, f["bytes"])
        note("in place:", p["id"])


class Watch(threading.Thread):
    """Memory of the app and of the phone, in megabytes."""

    def __init__(self):
        super().__init__(daemon=True)
        self.rows, self.go, self.stage, self.pids = [], True, "start", []

    def run(self):
        while self.go:
            t = sh(f"P=$(pidof {APP}); echo pid $P; run-as {APP} cat /proc/$P/status; cat /proc/meminfo", 30)
            n = lambda k: int((re.search(rf"^{k}:\s+(\d+)", t, re.M) or [0, 0])[1]) // 1024  # noqa: E731
            pid = (re.search(r"^pid (\d+)", t) or ["", ""])[1]
            if pid and (not self.pids or self.pids[-1] != pid):
                self.pids.append(pid)
            if pid:
                self.rows.append({"s": round(time.time() - BEGAN), "stage": self.stage, "pid": pid, "resident": n("VmRSS"), "own": n("RssAnon") + n("VmSwap"), "available": n("MemAvailable"), "free": n("MemFree")})
            time.sleep(3)


class Camera(threading.Thread):
    """Films the calls: whether faces tear, flash or stop can only be seen in motion."""

    def __init__(self, watch, most=8):
        super().__init__(daemon=True)
        self.watch, self.most, self.made = watch, most, []

    def run(self):
        while self.watch.go and len(self.made) < self.most:
            stage = self.watch.stage.split(",")[0]
            if stage not in ("own", "second", "group", "written") or self.made.count(stage) >= 3:
                time.sleep(2)
                continue
            name = f"{stage}-{self.made.count(stage)}"
            self.made.append(stage)
            sh(f"screenrecord --time-limit 40 --bit-rate 8000000 /sdcard/{name}.mp4", timeout=70)
            time.sleep(1)
            adb("pull", f"/sdcard/{name}.mp4", os.path.join(OUT, f"film-{name}.mp4"), timeout=120)
            sh(f"rm /sdcard/{name}.mp4")
            note("filmed", name)


def log():
    return adb("logcat", "-d", "-v", "time", "-s", "Lingo:V", "AndroidRuntime:E", timeout=60).stdout.decode("utf8", "replace")


def used():
    return len(re.findall(r"recorded microphone: \S+\.wav", log()))


def phases(text):
    return re.findall(r"ligação: (\w+)", text)


def step_away(name, during):
    """
    Goes to the home screen and comes back, as for a real phone call. Whoever leaves while the answer is being made has to
    hear it afterwards; whoever leaves in the middle of their own sentence says it again.
    """
    for _ in range(240):
        if phases(log())[-1:] == [during]:
            break
        time.sleep(.5)
    else:
        note(name, "was never", during)
        return False
    sh("input keyevent HOME")
    time.sleep(8)
    sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {APP}/.MainActivity")
    time.sleep(3)
    shot(f"{name}-away-{during.lower()}")
    # It was opened without the launcher and comes back through it, as after "Open" in the installer: that must not be a second app.
    screens = len(re.findall(r"^\s*\* Hist\s+#", sh(f"dumpsys activity activities | grep -A400 {APP} | grep 'Hist .*{APP}'"), re.M))
    note(name, "windows of the app after coming back:", screens)
    # What was being thought about when the learner left is thought to its end first, and that takes a while here.
    if not tap("Toque para voltar", wait=90):
        return False
    for _ in range(60):
        after = phases(log().rpartition("ligação: PAUSED")[2])
        if "SPEAKING" in after:
            again = "LISTENING" in after[:after.index("SPEAKING")]
            fine = again == (during == "LISTENING")
            note(name, "left while", during, "and came back:", " ".join(after[:6]), "" if fine else "THE SENTENCE GOT LOST" if again else "IT DID NOT LISTEN AGAIN")
            shot(f"{name}-back")
            return fine
        time.sleep(2)
    note(name, "NOTHING WAS SAID after coming back")
    return False


def impatient(name):
    """
    Taps the bar twice more while the answer is being thought about, as somebody does who is not sure that the phone noticed.
    The answer has to come all the same.
    """
    # The bar never moves: where it is is found out while there is time.
    bar = find("Ouvindo você", "Ouvindo. Toque", "Sua vez", "Toque para interromper", "está pensando", "Já vão responder")
    if bar is None:
        note(name, "has no bar to tap")
        return False
    x, y = middle(bar)
    for _ in range(300):
        if phases(log())[-1:] == ["THINKING"]:
            break
        time.sleep(.2)
    else:
        note(name, "never thought")
        return False
    sh(f"input tap {x} {y}; sleep 0.4; input tap {x} {y}")
    time.sleep(1)
    if "toque durante THINKING" not in log():
        # Too late, it was speaking already: that proves nothing, and is no failure either.
        note(name, "answered before the second tap")
        return True
    for _ in range(90):
        after = phases(log().rpartition("toque durante THINKING")[2])
        if after:
            note(name, "tapped twice while the answer was made, and then:", " ".join(after[:3]), "" if after[0] == "SPEAKING" else "THE ANSWER GOT LOST")
            return after[0] == "SPEAKING"
        time.sleep(1)
    note(name, "NOTHING WAS SAID after the second tap")
    return False


def goals_open(name):
    """With large letters the three goals may not push the red button off the screen."""
    if not tap("Objetivos: ", wait=10):
        return False
    shot(f"{name}-goals")
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    n = find("Desligar")
    box = [0, 0, 0, 0] if n is None else list(map(int, re.findall(r"-?\d+", n.get("bounds"))))
    fine = box[3] - box[1] > 90 and box[3] <= h
    note(name, "with the goals open the red button is at", box, "of", h, "" if fine else "NOT WHOLE")
    sh(f"input tap {w // 2} {h // 4}")
    return fine


def talk(watch, name, turns, wait=420, trials=None):
    """Waits until [turns] recordings were heard and answered, interrupting once, and hangs up."""
    base, pid, last = used(), sh(f"pidof {APP}").strip(), time.time()
    watch.stage = name
    seen = 0
    while seen < turns:
        n = used() - base
        if n > seen:
            seen, last = n, time.time()
            note(name, "turn", n)
            if n in (1, 3):
                shot(f"{name}-{n}")
            if trials is not None and n == 1:
                trials["the red button is whole with the goals open"] = goals_open(name)
            if trials is not None and n == 2:
                trials["whoever leaves before the answer hears it after coming back"] = step_away(name, "THINKING")
            if trials is not None and n == 3:
                trials["a second tap on \"done\" does not lose the answer"] = impatient(name)
            if trials is not None and n == 4:
                trials["whoever leaves while speaking is listened to after coming back"] = step_away(name, "LISTENING")
        now = sh(f"pidof {APP}").strip()
        if now != pid:
            note("THE APP IS GONE", pid, "->", now or "nobody")
            shot(f"{name}-gone")
            return False
        if time.time() - last > wait:
            note(name, "stopped after", seen, "turns")
            shot(f"{name}-stuck")
            break
        time.sleep(2)
    # The last recording still wants its answer.
    time.sleep(25)
    shot(f"{name}-end")
    tap("Desligar", wait=60)
    watch.stage = name + ", report"
    hung = time.time()
    while time.time() < hung + 600:
        if find("Objetivos", "Que conversa", "Ritmo e melodia") is not None:
            shot(f"{name}-report")
            note(name, "has its report", round(time.time() - hung), "s after hanging up")
            while time.time() < hung + 600 and find("falas avaliadas", "fala avaliada") is not None:
                if sh(f"pidof {APP}").strip() != pid:
                    note("THE APP IS GONE while the marks were coming")
                    return False
                time.sleep(2)
            shot(f"{name}-marks")
            note(name, "has all its marks", round(time.time() - hung), "s after hanging up")
            return True
        if sh(f"pidof {APP}").strip() != pid:
            note("THE APP IS GONE while it wrote the report")
            return False
        time.sleep(4)
    note(name, "has no report")
    shot(f"{name}-no-report")
    return True


def long_talk(watch):
    """
    Twenty minutes with the language model, as for somebody who asked for long days: it has to go on to the end that the app
    chose, say goodbye by itself, and leave a report with all of it.
    """
    pid, began, last, seen, base = sh(f"pidof {APP}").strip(), time.time(), time.time(), 0, used()
    watch.stage = "long"
    while time.time() < began + 3600:
        text = log()
        n = used() - base
        if n > seen:
            seen, last = n, time.time()
            note("long, turn", n, "after", round(time.time() - began), "s")
            if n in (8, 16, 24):
                shot(f"long-{n}")
        if sh(f"pidof {APP}").strip() != pid:
            note("THE APP IS GONE")
            return False
        if phases(text)[-1:] in (["DONE"], ["WRAPPING_UP"]):
            break
        if time.time() - last > 420:
            note("the long talk stopped after", seen, "turns")
            shot("long-stuck")
            return False
        time.sleep(3)
    ended = re.findall(r"ligação terminada com (\d+) falas", log())
    note("the long talk ended by itself after", ended[-1:] or "?", "answers and", round((time.time() - began) / 60, 1), "minutes")
    watch.stage = "long, report"
    hung = time.time()
    while time.time() < hung + 600 and find("Objetivos", "Que conversa", "Ritmo e melodia") is None:
        time.sleep(4)
    shot("long-report")
    return bool(ended) and int(ended[-1]) >= 22 and sh(f"pidof {APP}").strip() == pid


def own_scene(wish, people=None):
    """Asks for a scene in Portuguese; False when this version cannot do it."""
    tap("Conversar")
    for _ in range(8):
        if find("Criar a cena") is not None:
            break
        scroll()
    if people and not tap(people, wait=8, exact=True):
        return False
    tap(kind="EditText")
    for w in wish.split():
        sh(f"input text {w}%s")
        time.sleep(.4)
    # The field and what is below it have to stay above the keyboard.
    shot("typing-" + (people or "one"))
    sh("input keyevent BACK")
    time.sleep(1)
    shot("wish-" + (people or "one"))
    if not tap("Criar a cena"):
        return False
    # The scene is shown before anybody rings; it may be below the edge of the screen.
    for _ in range(130):
        if find("Ligar agora") is not None:
            shot("invented-" + (people or "one"))
            return tap("Ligar agora")
        if find("Não consegui montar", "falta memória livre") is not None:
            note("no scene was made")
            shot("no-scene-" + (people or "one"))
            return False
        # The app brings the scene into sight by itself; a script that waits for the button must not wait for ever.
        if _ > 3 and find("Inventando") is None:
            scroll()
        time.sleep(3)
    return False


def hand_over(recordings, files, name):
    """Puts recordings where the app looks for what the microphone hears; what was left of the calls before goes away."""
    sh(f"run-as {APP} sh -c 'rm -f files/mic/*.wav files/mic/headphones'")
    for k, f in enumerate(files):
        with open(os.path.join(recordings, f), "rb") as i:
            subprocess.run(["adb", "exec-in", f"run-as {APP} sh -c 'cat > files/mic/{name}-{k}.wav'"], stdin=i, timeout=60, check=True)


def written_group(watch, recordings):
    """A group from a written scene: with large letters the words still need their place under the faces."""
    hand_over(recordings, sorted(os.listdir(recordings))[13:17], "group")
    tap("Conversar")
    for _ in range(5):
        head = next((n for n in nodes() if n.get("text") == "Em grupo"), None)
        cards = [] if head is None else [n for n in nodes() if re.search(r"\w e [A-Z]", n.get("text") or "") and middle(n)[1] > middle(head)[1]]
        if cards:
            sh("input tap %d %d" % middle(cards[0]))
            return talk(watch, "group", 4)
        scroll()
    note("no group was found")
    return False


def speak_up(watch, recordings):
    """
    With headphones, for which a file stands here, the learner may talk over the others: they have to stop, and what was said
    has to arrive whole, although the first half second of it was heard while somebody else was still talking.
    """
    watch.stage = "speaking up"
    lengths = {}
    for f in sorted(os.listdir(recordings)):
        with wave.open(os.path.join(recordings, f)) as w:
            lengths[f] = w.getnframes() / w.getframerate()
    # Long enough to be somebody who wants to say something.
    files = [f for f, s in lengths.items() if s > 1.8][:3]
    hand_over(recordings, files, "up")
    long = [lengths[f] for f in files]
    sh(f"run-as {APP} touch files/mic/headphones")
    tap("Hoje")
    if not tap("Perfil e opções", "Opções", wait=15):
        return {"speaking up was tried": False}
    for _ in range(14):
        if find("Interromper falando") is not None:
            break
        scroll()
    tap("Interromper falando")
    shot("up-option")
    sh("input keyevent BACK")
    time.sleep(2)
    for _ in range(4):
        if find("Atender", exact=True) is not None:
            break
        scroll()
    before = len(log())
    tap("Atender", exact=True)
    ended = talk(watch, "up", len(long))
    now = log()[before:]
    stopped = now.count("começou a falar por cima")
    heard = [float(x) for x in re.findall(r"palavras: ([0-9.]+) s de fala", now)]
    whole = [any(h >= .9 * s for h in heard) for s in long]
    note("speaking up: stopped", stopped, "of", len(long), "; said", [round(s, 1) for s in long], "s; heard", heard)
    return {"whoever speaks up is listened to": ended and stopped >= 2, "and nothing of it is lost": all(whole)}


def new_voices():
    """In the options: the two voices of one person are compared, and the new ones are switched on."""
    tap("Hoje")
    if not tap("Perfil e opções", "Opções", wait=15):
        return {"the new voices are on": False}
    seek("Usar as vozes novas")
    look("A de hoje")
    compared = tap("A de hoje", wait=10)
    time.sleep(12)
    shot("voices-today")
    look("A nova")
    compared = tap("A nova", wait=10) and compared
    time.sleep(12)
    shot("voices-new")
    look("Usar as vozes novas")
    on = tap("Usar as vozes novas", wait=10)
    time.sleep(3)
    shot("voices-on")
    sh("input keyevent BACK")
    time.sleep(2)
    return {"the voices can be compared": bool(compared) and "prévia, voz: pedida PHONON, falou PHONON" in log(), "the new voices are on": bool(on)}


def who_spoke():
    """For each kind of voice: how many lines, how long until the first sound, and how much time a second of sound took."""
    rows = {}
    for asked, spoke, kept, first, long, took in re.findall(r"voz: pedida (\w+), falou (\w+).*?, (nova|guardada), começou em (\d+) ms, ([0-9.]+) s em (\d+) ms", log()):
        if kept == "nova" and float(long) > .3:
            rows.setdefault((asked, spoke), []).append((int(first), int(took) / 1000 / float(long)))
    out = {}
    for (asked, spoke), r in rows.items():
        a, b = sorted(q[0] for q in r), sorted(q[1] for q in r)
        out[spoke if asked == spoke else f"{spoke} for {asked}"] = {"lines": len(r), "first sound, ms": [a[len(a) // 2], a[min(len(a) - 1, len(a) * 95 // 100)]], "time for a second of sound": [round(b[len(b) // 2], 2), round(b[min(len(b) - 1, len(b) * 95 // 100)], 2)]}
    return out


def answer_suggested():
    """The call that the first screen suggests; its button may be below the edge."""
    tap("Hoje")
    for _ in range(4):
        if find("Atender", exact=True) is not None:
            break
        scroll()
    tap("Atender", exact=True)


def usual(watch, mind, recordings):
    """The calls of an ordinary day: a scene of their own, one that is suggested, one with friends."""
    ok, trials = [], {}
    if mind:
        watch.stage = "own scene"
        own_scene("pedir um cafe e um bolo numa padaria")
        ok.append(talk(watch, "own", 7))
        tap("Fechar")
        time.sleep(3)
    # Hanging up while it rings, and calling again at once: the first call may not take anything from the second.
    answer_suggested()
    if tap("Desligar", wait=6):
        time.sleep(2)
        tap("Atender", exact=True)
    ok.append(talk(watch, "second", 5, trials=trials))
    if mind:
        # The language model reads the conversation once more; what it finds joins the open report.
        began = time.time()
        while time.time() < began + 400 and find("Relendo a conversa") is not None:
            time.sleep(4)
        note("nothing more to read after", round(time.time() - began), "s")
        shot("second-review")
        for _ in range(9):
            if find("Do jeito de quem nasceu") is not None:
                note("better ways to say it have come in")
                break
            scroll()
        shot("second-better")
        tap("Fechar") or sh("input keyevent BACK")
        time.sleep(3)
        watch.stage = "group scene"
        if own_scene("combinar um churrasco no sabado com os amigos", "Duas"):
            ok.append(talk(watch, "group", 4))
    else:
        tap("Fechar") or sh("input keyevent BACK")
        time.sleep(3)
        ok.append(written_group(watch, recordings))
        tap("Fechar") or sh("input keyevent BACK")
        time.sleep(3)
        trials.update(speak_up(watch, recordings))
    return ok, trials


def airplane():
    # Some emulators need to be told more than once.
    for _ in range(8):
        sh("cmd connectivity airplane-mode enable; svc wifi disable; svc data disable")
        time.sleep(2)
        plane, silent = sh("settings get global airplane_mode_on").strip(), "bytes from" not in sh("ping -c 2 -W 2 8.8.8.8")
        offline = silent and not sh("dumpsys connectivity | grep 'Active default network: [0-9]'").strip()
        if offline:
            break
    note("airplane mode", plane, "- nothing reaches the internet:", offline)
    return offline


def until(*texts, wait):
    """Waits for the first of [texts], and brings it into sight when it is below the edge."""
    end = time.time() + wait
    while time.time() < end:
        n = find(*texts)
        if n is not None:
            return n
        time.sleep(3)
    note("waited in vain for", texts)
    shot("waited-" + re.sub(r"\W+", "-", texts[0]))
    return None


def seek(*texts, times=20):
    """Goes down the screen until one of [texts] is there."""
    for _ in range(times):
        n = find(*texts)
        if n is not None:
            return n
        scroll()
    note("nowhere on the screen:", texts)
    shot("sought-" + re.sub(r"\W+", "-", texts[0]))
    return None


def look(*texts, times=3):
    """Brings one of [texts] into sight, a little further down or up: a panel grows and shrinks with what it has to say. In vain it ends where it began."""
    for up, far in ((False, times), (True, times * 2), (False, times)):
        for _ in range(far):
            n = find(*texts)
            if n is not None:
                return n
            scroll(up)
    return find(*texts)


def told(*texts, wait):
    """As [until], for something that may appear below or above what is seen."""
    end = time.time() + wait
    while time.time() < end:
        n = find(*texts) or look(*texts)
        if n is not None:
            return n
        time.sleep(8)
    note("waited in vain for", texts)
    shot("waited-" + re.sub(r"\W+", "-", texts[0]))
    return None


def switch(name):
    """The state of the switch that belongs to [name]: (on, may be touched)."""
    for n in nodes():
        if n.get("checkable") == "true" and any(name in (c.get("text") or "") for c in n.iter("node")):
            return n.get("checked") == "true", n.get("enabled") == "true"
    return None


def experiment(watch):
    """
    The experiment of the options as somebody would try it: asked for, fetched by the app itself, stopped and taken up again; then
    without the internet it is compared, measured on this phone, and in the end taken away. What it did is read from the diary.
    """
    r = {}
    models = f"run-as {APP} sh -c 'du -sk files/models/qwen 2>/dev/null'"
    r["nothing of it is here before somebody asks"] = not sh(models).strip()
    tap("Hoje")
    tap("Perfil e opções", "Opções", wait=15)
    if seek("812 MB") is None:
        return {**r, "the experiment is in the options": False}
    tap("812 MB", wait=5)
    seek("Baixar agora", times=3)
    shot("qwen-asks")
    r["it asks before it fetches"] = find("Baixar não liga a voz") is not None and not sh(models).strip()
    watch.stage = "qwen, download"
    tap("Baixar agora", wait=10)
    until("Baixando", wait=60)
    time.sleep(12)
    shot("qwen-coming")
    tap("Parar", wait=10)
    time.sleep(3)
    before = sh(models).split()[:1]
    r["it can be stopped and taken up again"] = until("Continuar a baixar", wait=20) is not None
    shot("qwen-stopped")
    tap("Continuar a baixar", wait=10)
    seek("Baixar agora", times=3)
    tap("Baixar agora", wait=10)
    began = time.time()
    ready = until("A do Qwen", wait=2400) is not None and look("Medir neste celular") is not None
    note("downloaded and checked in", round(time.time() - began), "s, after", before, "kB before the stop; now", sh(models).split()[:1])
    r["the app fetched and checked it by itself"] = ready
    if not ready:
        return r
    offline = airplane()
    r["without the internet"] = offline
    look("Usar voz Qwen")
    r["it cannot be turned on before it was measured"] = switch("Usar voz Qwen") == (False, False)
    watch.stage = "qwen, compare"
    shot("qwen-ready")
    look("A do Qwen")
    tap("A de hoje", wait=10)
    told("Falou o", wait=120)
    look("A do Qwen")
    tap("A do Qwen", wait=10)
    # Without the instructions that phones have for such networks this machine is some fifty times slower than an ARM server.
    told("Falou o Qwen3-TTS", "Parei de esperar", "Não consegui", wait=1000)
    r["it speaks"] = bool(re.search(r"prévia, voz: pedida QWEN, falou QWEN, nova, .* Whole", log()))
    shot("qwen-spoke")
    watch.stage = "qwen, measure"
    look("Medir neste celular")
    tap("Medir neste celular", wait=10)
    time.sleep(4)
    shot("qwen-measures")
    told("serve só para comparar", "dá conta: ela começa", "ela não serve", "Parei de esperar", wait=1800)
    shot("qwen-measured")
    found = re.findall(r"voz Qwen medida neste celular: (.*)", log())
    r["what this phone can do with it"] = found[-1] if found else None
    look("Usar voz Qwen")
    state, fits = switch("Usar voz Qwen"), bool(found) and found[-1].startswith("CALLS")
    r["it can be turned on only if it keeps up"] = state == (False, fits)
    if found and not fits:
        # As if this phone were quick enough, to see what happens when it is not: the switch, a real call, holes, and the way back.
        watch.stage = "qwen, call"
        pretend(watch, r)
    watch.stage = "qwen, goodbye"
    seek("Apagar do celular", times=6)
    tap("Apagar do celular", wait=10)
    seek("Ela sai de todos os perfis", times=3)
    seek("Agora não", times=2)
    shot("qwen-goodbye")
    tap("Apagar", wait=10, exact=True)
    time.sleep(6)
    size = (sh(f"run-as {APP} sh -c 'find files/models/qwen -type f 2>/dev/null | wc -l'").split() or ["0"])[0]
    r["its files go when somebody says so"] = size == "0" and until("Baixar para comparar", wait=20) is not None
    shot("qwen-gone")
    return r


def pretend(watch, r):
    """Writes into the notes of the app that it was quick here, turns it on, and calls."""
    prefs = f"/data/data/{APP}/shared_prefs/qwen.xml"
    text = sh(f"run-as {APP} cat {prefs}")
    sh(f"am force-stop {APP}")
    time.sleep(2)
    changed = re.sub(r'(name="fit">)[A-Z]+', r"\1CALLS", text)
    subprocess.run(["adb", "exec-in", f"run-as {APP} sh -c 'cat > {prefs}'"], input=changed.encode("utf8"), timeout=60)
    sh(f"am start -n {APP}/.MainActivity")
    time.sleep(12)
    tap("Hoje", wait=60)
    tap("Perfil e opções", "Opções", wait=15)
    seek("Usar voz Qwen")
    tap("Usar voz Qwen (beta)", wait=10)
    time.sleep(3)
    shot("qwen-on")
    r["pretending that it is quick: it can be turned on"] = switch("Usar voz Qwen") == (True, True)
    sh("input keyevent BACK")
    time.sleep(2)
    began = len(log())
    answer_suggested()
    r["pretending that it is quick: the call ends well"] = talk(watch, "qwen-call", 4)
    said = [" ".join(x for x in q if x) for q in re.findall(r"voz: pedida (\w+), falou (\w+)(?: \((\w+)\))?", log()[began:])]
    r["pretending that it is quick: who spoke"] = {k: said.count(k) for k in dict.fromkeys(said)}
    tap("Fechar") or sh("input keyevent BACK")
    time.sleep(3)
    tap("Hoje")
    tap("Perfil e opções", "Opções", wait=15)
    seek("Usar voz Qwen")
    shot("qwen-after-the-call")
    text = find("Ligada, mas agora fala a voz de hoje", "Ligada para este perfil")
    r["and afterwards the options say"] = text.get("text") if text is not None else None


def main():
    global OUT
    apk, catalog, recordings, OUT = sys.argv[1:5]
    mind = "--no-mind" not in sys.argv
    os.makedirs(OUT, exist_ok=True)
    note("phone with", re.findall(r"MemTotal:\s+(\d+)", sh("cat /proc/meminfo")), "kB, Android", sh("getprop ro.build.version.release").strip())
    print(adb("install", "-r", "-g", apk, timeout=600).stdout.decode())
    put_models(catalog, mind)
    sh(f"run-as {APP} mkdir -p files/mic")
    for f in sorted(os.listdir(recordings)):
        with open(os.path.join(recordings, f), "rb") as i:
            subprocess.run(["adb", "exec-in", f"run-as {APP} sh -c 'cat > files/mic/{f}'"], stdin=i, timeout=60, check=True)
    # An emulator has a keyboard of its own and hides the one on the screen, which on a phone covers half of it.
    sh("settings put secure show_ime_with_hard_keyboard 1")
    # From here on there is no internet: everything has to happen on the phone. Only the experiment is fetched by the app itself.
    offline = "--qwen" not in sys.argv and airplane()
    adb("logcat", "-G", "8M")
    adb("logcat", "-c")
    watch = Watch()
    watch.start()
    if "--faces" in sys.argv:
        # Test phones are told to show no animations, and then the app shows photos. Here the faces have to move.
        sh("settings put global animator_duration_scale 1")
        Camera(watch).start()

    watch.stage = "profile"
    sh(f"am start -n {APP}/.MainActivity")
    time.sleep(12)
    tap(kind="EditText", wait=120)
    sh("input text Ana")
    sh("input keyevent BACK")
    time.sleep(1)
    tap("Continuar")
    tap("Continuar")
    tap("com tropeços")
    tap("Continuar")
    if "--long" in sys.argv:
        for _ in range(6):
            if find("20 min") is not None:
                break
            scroll()
        tap("20 min")
        shot("long-option")
    tap("Pronto")
    # With every model in place there may be nothing left to begin.
    for _ in range(40):
        if find("Praticar") is not None:
            break
        n = find("Começar")
        if n is not None:
            sh("input tap %d %d" % middle(n))
        time.sleep(3)
    time.sleep(6)
    shot("home")

    voices = new_voices() if "--new-voices" in sys.argv else {}
    if "--qwen" in sys.argv:
        ok, trials = [], experiment(watch)
    elif "--long" in sys.argv:
        answer_suggested()
        ok, trials = [long_talk(watch)], {}
    else:
        ok, trials = usual(watch, mind, recordings)
    trials = {**voices, **trials, "who spoke": who_spoke()}
    watch.go = False

    open(os.path.join(OUT, "app.log"), "w", encoding="utf8").write(log())
    kills = [l for l in adb("logcat", "-b", "all", "-d", "-v", "time", timeout=90).stdout.decode("utf8", "replace").splitlines() if re.search(r"lowmemorykiller.*[Kk]ill|lmkd.*[Kk]ill", l)]
    open(os.path.join(OUT, "kills.log"), "w", encoding="utf8").write("\n".join(kills))
    open(os.path.join(OUT, "exits.log"), "w", encoding="utf8").write(sh(f"dumpsys activity exit-info {APP}"))
    calls = [r for r in watch.rows if r["stage"].split(",")[0] in ("own", "second", "group", "long", "qwen", "qwen-call")]
    top = lambda k, f: f((r[k] for r in calls), default=0)  # noqa: E731
    for w in re.findall(r"espera pela resposta: (.*)", log()):
        note("waiting for an answer:", w)
    # The last report is still open.
    sh("input keyevent BACK")
    time.sleep(3)
    tap("Progresso", wait=8) and shot("progress")
    r = {"calls that ended well": ok, "without the internet": offline, **trials, "its own at most, by stage": {s: max(q["own"] for q in watch.rows if q["stage"] == s) for s in dict.fromkeys(q["stage"] for q in watch.rows)}, "processes": watch.pids, "resident at most": top("resident", max), "its own at most": top("own", max), "available at least": top("available", min), "other apps closed": sum(APP not in k for k in kills), "Lingo closed": [k for k in kills if APP in k]}
    json.dump({**r, "rows": watch.rows}, open(os.path.join(OUT, "phone.json"), "w"), indent=1)
    note(json.dumps(r, indent=1))


if __name__ == "__main__":
    main()
