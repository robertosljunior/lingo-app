"""The pilot with Brazilians, from the first number to the last deleted file (P1-02, P1-07). For the local disk of the owner and nothing else.

usage: python pilot.py new <folder> --judge <judge.json>                       makes the folder and freezes which judge will be examined
       python pilot.py person <folder> --part exam|tune --region NE --age 30-39 --sex f|m|o --level B1 --years 4 --signed 2027-01-10
       python pilot.py bring <folder> P01 A07 <file.wav> [--noise]             takes a recording in, without its name and its tags
       python pilot.py bring <folder> P01 B03 <file.wav> --text "what was said"
       python pilot.py mark <folder> 1|2                                       the page of one of the two who listen
       python pilot.py decide <folder>                                         the page of the third, only where the two disagree
       python pilot.py list <folder> exam|tune                                 list.jsonl and the sound for the bench of the app (core/…/bench/Bench.kt)
       python pilot.py agree <folder>                                          how far the two agree, sound by sound (Cohen's kappa)
       python pilot.py tune <folder> [heard.jsonl]                             the table for the four people of the adjustment, as often as wanted
       python pilot.py exam <folder> [heard.jsonl]                             the table for the people of the exam. Once
       python pilot.py remove <folder> P03 <code>                              somebody changed their mind: everything of theirs goes today
       python pilot.py expire <folder>                                         ninety days after the report every recording and every mark goes
       python pilot.py status <folder>                                         who, how much, what is missing, how many days are left

The rules are those of docs/android-next/piloto-pt-br.md. What this file does about them:
  * No name, telephone or e-mail is asked for, and none fits anywhere. A person is P01, a region, ten years of age and how long they have studied. The
    signed paper, with the name and the number on it, stays outside of the computer; the code printed when a person is taken in is theirs, and is
    what they show to be forgotten.
  * A recording gets another name, loses everything in the file that is not sound, and is only ever heard through a page of this computer. Who listens
    sees neither the number of the person nor what the app said.
  * The folder may not be inside a repository of Git nor in one that a cloud copies, and carries a mark (PILOTO.json) at which every tool that teaches
    a network stops (tools/lab/rights.py).
  * The exam is held once. A second time it would be training.

Only the standard library is needed. The rehearsal, with made-up people and drawn tones: python -m unittest discover -s android/tools/pilot
"""
from __future__ import annotations

import argparse
import collections
import datetime
import gzip
import hashlib
import http.server
import json
import os
import random
import re
import secrets
import shutil
import sys
import threading
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", "..", ".."))
LEXICON = os.path.join(ROOT, "android", "app", "src", "main", "assets", "lexicon.bin")
MARKER, COPIES, DAYS = "PILOTO.json", "app", 90
CLOUDS = ("onedrive", "dropbox", "google drive", "googledrive", "meu drive", "my drive", "icloud", "creative cloud", "box sync")

# The order of the letters in lexicon.bin, see tools/content/build_lexicon.py and Lexicon.kt.
PHONES = "AA AE AH AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S SH T TH UH UW V W Y Z AO ZH".split()
MERGE = {"AO": "AA", "ZH": "SH"}
VOWELS = set("AA AE AH AO AW AY EH ER EY IH IY OW OY UH UW".split())
SHOWN = dict(zip(PHONES, "ɑ æ ʌ aʊ aɪ b tʃ d ð ɛ ɝ eɪ f ɡ h ɪ iː dʒ k l m n ŋ oʊ ɔɪ p ɹ s ʃ t θ ʊ uː v w j z ɔː ʒ".split()))
AS_IN = dict(zip(PHONES, "hot cat cup now my bed chair dog this bed bird day fish go house sit see job key light man no sing go boy pen red sun she time think book food very we yes zoo law vision".split()))
LITTLE = set("the a an and to of in on at for from with is are was were be been am do does did have has had can could will would should may might must i you he she it we they me him her us them my your his its our their "
             "this that these those as or but if so not than then there what who when where which how why all some any no up out by into about".split())

# What is asked about, by the names that the app uses for them (core/learning/Skill.kt): the difficulties of the protocol and no others.
STOPS = set("T D K P V B G F S Z CH JH SH TH DH".split())
REGIONS = {"N": "Norte", "NE": "Nordeste", "CO": "Centro-Oeste", "SE": "Sudeste", "S": "Sul"}
LEVELS = ("A2", "B1", "B2", "C1")
ANSWERS = ("certo", "trocado", "faltou", "vogal", "duvida")
TOUCHES = ("ligadas", "pausa", "ideias", "duvida")
CLEAR = ("sim", "esforco", "nao")

# AND-07, and the rule for links of item 147. Never lower than this.
LEAST, KAPPA, PRECISION, FOUND, FALSE, COVER = 20, .60, 80, 50, 5, 80
PEOPLE = {"exam": 10, "regions": 3, "sex": 4, "pieces": 200, "each": 15, "tune": 4, "tune pieces": 100}


class Stop(SystemExit):
    """Said in Portuguese, to whoever runs the pilot."""


def today():
    return datetime.date.today()


# ---------------------------------------------------------------------------------- the words and their sounds

_words = None


def sounds(word):
    """The first way the dictionary says a word: [sound, stress]. Empty for words it does not have."""
    global _words
    if _words is None:
        _words = {}
        with gzip.open(LEXICON) as f:
            for l in f.read().decode().splitlines():
                w, _, p = l.split("\t")
                out = []
                for c in p.split("|")[0]:
                    if c.isdigit():
                        out[-1][1] = int(c)
                    else:
                        out.append([PHONES[ord(c) - 64], -1])
                _words[w] = out
    return _words.get(word.lower().replace("’", "'"), [])


def plain(text):
    return re.findall(r"[a-z]+(?:'[a-z]+)*", text.lower().replace("’", "'"))


def family(word, ph, i):
    """The difficulty of a sound by its place, as SoundDiagnosis.difficulty names it; None for a sound that the pilot does not ask about."""
    p, stress = ph[i]
    p = MERGE.get(p, p)
    first, last = i == 0, i == len(ph) - 1
    after = None if last else MERGE.get(ph[i + 1][0], ph[i + 1][0])
    if p in ("TH", "DH"):
        return "snd." + p.lower()
    if p in ("IH", "IY"):
        return "snd.ih_iy" if stress > 0 and word not in LITTLE else None
    if p in ("AE", "EH"):
        return ("snd.ae" if p == "AE" else "snd.eh") if stress > 0 and word not in LITTLE else None
    if last and p in ("T", "D") and len(word) > 4 and word.endswith("ed"):
        return "snd.ed"
    if p in ("T", "D") and after in ("IH", "IY"):
        return "snd.ti" if p == "T" else "snd.di"
    if p == "R":
        return "snd.r" if first else None
    if p == "HH":
        return "snd.h" if first and word not in LITTLE else None
    if last and p in ("M", "N", "NG"):
        return "snd.nasal_end"
    if last and p == "Z":
        return "snd.z"
    if last and p in STOPS and len(ph) > 2:
        return "snd.final_cons"
    if first and p == "S" and after and after not in VOWELS:
        return "snd.snow" if after in ("M", "N", "L") else "snd.sk"
    return None


def may_grow(ph, i):
    """Where Portuguese lends a support vowel: before S and a consonant, after a consonant at the end."""
    p = MERGE.get(ph[i][0], ph[i][0])
    return i == 0 and p == "S" and len(ph) > 1 and ph[1][0] not in VOWELS or i == len(ph) - 1 and p in STOPS and len(ph) > 2


def questions(text):
    """What is asked about a sentence: sounds as "word.place", and the borders between two words that may touch."""
    words = plain(text)
    out = []
    for k, w in enumerate(words):
        ph = sounds(w)
        for i in range(len(ph)):
            f = family(w, ph, i)
            if f:
                p = MERGE.get(ph[i][0], ph[i][0])
                out.append({"id": f"{k}.{i}", "word": k, "sound": p, "shown": SHOWN[ph[i][0]], "as_in": AS_IN[ph[i][0]], "family": f, "grows": may_grow(ph, i)})
    at = [m.span() for m in re.finditer(r"[a-z]+(?:'[a-z]+)*", text.lower().replace("’", "'"))]
    borders = [k for k in range(1, len(words)) if sounds(words[k - 1]) and sounds(words[k]) and not text[at[k - 1][1]:at[k][0]].strip()]
    return words, out, borders


def reading():
    """The sixteen sentences that everybody reads: number -> text."""
    with open(os.path.join(HERE, "sentences.tsv"), encoding="utf8") as f:
        return dict(l.rstrip("\n").split("\t") for l in f if l.strip() and not l.startswith("#"))


# ---------------------------------------------------------------------------------- the folder

class Pilot:
    def __init__(self, folder, opening=False):
        self.home = os.path.abspath(folder)
        if opening:
            return
        if not os.path.exists(self.path(MARKER)):
            raise Stop(f"{folder} não é uma pasta do piloto. Crie uma com: pilot.py new <pasta> --judge <judge.json>")
        self.about = self.read(MARKER)
        self.people = self.read("pessoas.json")
        self.pieces = self.lines("trechos.jsonl")

    def path(self, *names):
        return os.path.join(self.home, *names)

    def read(self, name):
        with open(self.path(name), encoding="utf8") as f:
            return json.load(f)

    def lines(self, name):
        if not os.path.exists(self.path(name)):
            return []
        with open(self.path(name), encoding="utf8") as f:
            return [json.loads(l) for l in f if l.strip()]

    def write(self, name, value):
        """Whole or not at all: a full disk or a pulled plug never leaves half a file."""
        path = self.path(name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path + ".new", "w", encoding="utf8", newline="\n") as f:
            if name.endswith(".jsonl"):
                f.writelines(json.dumps(v, ensure_ascii=False) + "\n" for v in value)
            else:
                json.dump(value, f, ensure_ascii=False, indent=1)
            f.flush()
            os.fsync(f.fileno())
        os.replace(path + ".new", path)

    def save(self):
        self.write(MARKER, self.about)
        self.write("pessoas.json", self.people)
        self.write("trechos.jsonl", self.pieces)

    def note(self, what):
        """The diary says what was done and when, never what was said."""
        with open(self.path("diario.txt"), "a", encoding="utf8") as f:
            f.write(f"{today().isoformat()} {what}\n")

    def diary(self):
        if not os.path.exists(self.path("diario.txt")):
            return ""
        with open(self.path("diario.txt"), encoding="utf8") as f:
            return f.read()

    def due(self):
        """The day on which everything goes; None before the report."""
        r = self.about.get("report")
        return datetime.date.fromisoformat(r) + datetime.timedelta(days=self.about["days"]) if r else None

    def in_time(self):
        d = self.due()
        if d and today() >= d:
            raise Stop(f"O prazo venceu em {d.isoformat()}. Antes de qualquer outra coisa: pilot.py expire")
        return self

    def of(self, part):
        return [t for t in self.pieces if self.people[t["person"]].get("part") == part]

    def marks(self, who):
        """The last answer to each recording counts."""
        return {m["code"]: m for m in self.lines(f"marcas/{who}.jsonl")}


# The rehearsal looks no higher than its own folder: it does not matter where the computer keeps what is thrown away.
TOP = None


def unsafe(folder):
    """Why this place is no place for voices; None when nothing speaks against it."""
    at = os.path.abspath(folder)
    low = at.lower().replace("\\", "/")
    for c in CLOUDS:
        if c in low:
            return f"a pasta fica dentro de “{c}”, que copia tudo para a nuvem"
    while True:
        if os.path.exists(os.path.join(at, ".git")):
            return f"a pasta fica dentro de um repositório do Git ({at}). Uma pasta na raiz do disco, como C:/piloto, serve"
        up = os.path.dirname(at)
        if up == at or at == TOP:
            return None
        at = up


def fingerprint(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read().replace(b"\r\n", b"\n")).hexdigest()


def new(folder, judge):
    why = unsafe(folder)
    if why:
        raise Stop(f"Aqui não: {why}.")
    if os.path.exists(folder) and os.listdir(folder):
        raise Stop("A pasta já tem coisas dentro. O piloto quer uma só para ele.")
    os.makedirs(folder, exist_ok=True)
    with open(judge, encoding="utf8") as f:
        j = json.load(f)
    p = Pilot(folder, opening=True)
    p.about = {
        "what": "Gravações de um piloto com pessoas que aceitaram. É um exame: não treina nada, não sai deste computador, e tem dia para ser apagado.", "never teach": True,
        "began": today().isoformat(), "days": DAYS, "judge": {"name": j.get("judge"), "commit": j.get("commit"), "sha256": fingerprint(judge)}, "report": None,
    }
    p.people, p.pieces = {}, []
    p.save()
    for d in ("som", "marcas", "contas"):
        os.makedirs(p.path(d), exist_ok=True)
    p.note(f"pasta criada; juiz congelado: {j.get('judge')} {str(j.get('commit'))[:7]}")
    print(f"Pasta do piloto pronta. Juiz congelado: {j.get('judge')} ({str(j.get('commit'))[:7]}).\nO disco tem senha? A pasta só vale o que vale a senha dele (BitLocker, em Configurações).")
    return p


def person(p, part, region, age, sex, level, years, signed):
    """A number and a code, and nothing that leads back to somebody."""
    if part not in ("exam", "tune"):
        raise Stop("A pessoa é do exame (exam) ou do ajuste (tune). Nunca dos dois.")
    if region not in REGIONS:
        raise Stop("Região: " + ", ".join(REGIONS))
    m = re.fullmatch(r"(\d\d)-(\d\d)", age)
    if not m or int(m[2]) - int(m[1]) != 9 or int(m[1]) % 10:
        raise Stop("Idade é uma faixa de dez anos, como 30-39. A idade exata não entra.")
    if int(m[1]) < 20 and age != "10-19":
        raise Stop("Faixa que não existe.")
    if int(m[1]) < 18:
        raise Stop("Menores de 18 anos ficam fora deste piloto. Quem tem 18 ou 19 entra como 20-29.")
    if level not in LEVELS:
        raise Stop("Nível: " + ", ".join(LEVELS))
    if sex not in ("f", "m", "o"):
        raise Stop("Sexo: f, m ou o.")
    try:
        when = datetime.date.fromisoformat(signed)
    except ValueError:
        raise Stop("Sem a data em que a pessoa assinou o consentimento, ela não entra (AAAA-MM-DD).") from None
    if when > today():
        raise Stop("A assinatura não pode ser de amanhã.")
    n = f"P{len(p.people) + 1:02d}"
    code = "".join(secrets.choice("ACDEFGHJKLMNPQRTUVWXY34679") for _ in range(8))
    p.people[n] = {"part": part, "region": region, "age": age, "sex": sex, "level": level, "years": int(years), "signed": signed, "code": hashlib.sha256(f"{n} {code}".encode()).hexdigest()}
    p.save()
    p.note(f"{n} entrou ({'exame' if part == 'exam' else 'ajuste'})")
    print(f"{n}. Código para pedir que tudo seja apagado: {code}\nEscreva o número e o código no papel da pessoa e entregue a ela. O código não fica guardado aqui.")
    return n, code


def bring(p, who, item, file, text=None, noise=False):
    """The sound alone: no name of a file, no tag, no date."""
    about = p.people.get(who)
    if about is None or "removed" in about:
        raise Stop(f"{who} não está no piloto.")
    if about["part"] == "exam" and exam_held(p):
        raise Stop("O exame já foi feito. Nada mais entra nele.")
    track = item[0]
    if not re.fullmatch(r"[AB]\d\d", item):
        raise Stop("O item é A01 a A16 (leitura) ou B01 em diante (fala livre).")
    if track == "A":
        text = reading().get(item)
        if text is None:
            raise Stop(f"Não há frase {item} em sentences.tsv.")
    if not text or not plain(text):
        raise Stop("Na fala livre é preciso escrever o que foi dito: --text \"…\"")
    try:
        with wave.open(file, "rb") as w:
            if (w.getframerate(), w.getnchannels(), w.getsampwidth()) != (16000, 1, 2):
                raise Stop("O som tem de ser como o app o recebe: 16 kHz, um canal, 16 bits.")
            pcm = w.readframes(w.getnframes())
    except wave.Error as e:
        raise Stop(f"Não é um arquivo WAV: {e}") from None
    name = f"{who}-{item}" + ("-ruido" if noise else "")
    if any(t["id"] == name for t in p.pieces):
        raise Stop(f"{name} já está aqui.")
    code = secrets.token_hex(6)
    with wave.open(p.path("som", code + ".wav"), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(16000)
        w.writeframes(pcm)
    p.pieces.append({"id": name, "code": code, "person": who, "track": track, "item": item, "text": text, "noise": bool(noise), "seconds": round(len(pcm) / 32000, 1), "sha256": hashlib.sha256(pcm).hexdigest()})
    p.save()
    return name


# ---------------------------------------------------------------------------------- listening

def check_answer(t, a, borders=True):
    """Every question has an answer, and every answer is one of those that exist; the first thing that is wrong, or None."""
    _, asked, links = questions(t["text"])
    for q in asked:
        x = a.get("sounds", {}).get(q["id"])
        if not x or x.get("a") not in ANSWERS:
            return f"falta responder sobre {q['id']}"
        if x["a"] == "trocado" and x.get("por") not in PHONES:
            return f"trocado por qual som? ({q['id']})"
        if x["a"] == "vogal" and not q["grows"]:
            return f"ali não cabe vogal de apoio ({q['id']})"
    for k in links if borders else ():
        if a.get("links", {}).get(str(k)) not in TOUCHES:
            return f"falta dizer como as palavras {k} e {k + 1} se encontraram"
    if a.get("clear") not in CLEAR:
        return "falta dizer se dá para entender"
    return None


def view(t):
    """What the page is told: the sentence and the questions. Not whose voice it is, nor what the app thinks."""
    words, asked, links = questions(t["text"])
    return {"code": t["code"], "text": t["text"], "words": words, "sounds": asked, "links": links}


def order(p, who):
    """Everybody hears the recordings in an order of their own, so that nobody gets tired at the same place."""
    out = sorted(p.pieces, key=lambda t: t["code"])
    random.Random(f"{who} {p.about['began']}").shuffle(out)
    return out


def clash(a, b):
    """Where the two do not say the same; what a sound was changed into does not matter for the table, and is not disputed."""
    s = [k for k in a["sounds"] if a["sounds"][k]["a"] != b["sounds"].get(k, {}).get("a")]
    l = [k for k in a["links"] if a["links"][k] != b["links"].get(k)]
    return s, l


def disputes(p):
    one, two, done = p.marks(1), p.marks(2), p.marks(3)
    out = []
    for t in sorted(p.pieces, key=lambda t: t["code"]):
        a, b = one.get(t["code"]), two.get(t["code"])
        if a and b:
            s, l = clash(a, b)
            if s or l:
                out.append((t, s, l, a, b, t["code"] in done))
    return out


class Page(http.server.BaseHTTPRequestHandler):
    """A page for one listener, on this computer only. The key in the address keeps other pages of the browser out."""
    pilot = who = key = None

    def log_message(self, *a):
        pass

    def answer(self, body, kind="application/json; charset=utf-8", status=200):
        if isinstance(body, (dict, list)):
            body = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; media-src 'self' blob:; base-uri 'none'; form-action 'none'")
        self.send_header("Referrer-Policy", "no-referrer")
        self.end_headers()
        self.wfile.write(body)

    def allowed(self):
        host = (self.headers.get("Host") or "").split(":")[0]
        parts = self.path.split("/")
        if host not in ("127.0.0.1", "localhost") or len(parts) < 2 or not secrets.compare_digest(parts[1], self.key):
            self.answer({"error": "não é daqui"}, status=403)
            return None
        return "/".join(parts[2:])

    def next(self):
        p = self.pilot
        if self.who == 3:
            left = [d for d in disputes(p) if not d[5]]
            if not left:
                return {"left": 0}
            t, s, l, a, b, _ = left[0]
            return {**view(t), "left": len(left), "disputed": {"sounds": {k: [a["sounds"][k], b["sounds"][k]] for k in s}, "links": {k: [a["links"][k], b["links"][k]] for k in l}}}
        done = p.marks(self.who)
        left = [t for t in order(p, self.who) if t["code"] not in done]
        return {**view(left[0]), "left": len(left)} if left else {"left": 0}

    def do_GET(self):
        path = self.allowed()
        if path is None:
            return
        if path == "":
            with open(os.path.join(HERE, "page.html"), "rb") as f:
                return self.answer(f.read(), "text/html; charset=utf-8")
        if path == "next":
            return self.answer(self.next())
        m = re.fullmatch(r"som/([0-9a-f]{12})", path)
        if m and any(t["code"] == m[1] for t in self.pilot.pieces):
            with open(self.pilot.path("som", m[1] + ".wav"), "rb") as f:
                return self.answer(f.read(), "audio/wav")
        return self.answer({"error": "não existe"}, status=404)

    def do_POST(self):
        path = self.allowed()
        if path is None:
            return None
        n = int(self.headers.get("Content-Length") or 0)
        if path != "save" or n > 200_000:
            return self.answer({"error": "não existe"}, status=404)
        try:
            a = json.loads(self.rfile.read(n))
            why = keep(self.pilot, self.who, a)
        except (ValueError, KeyError, TypeError, AttributeError) as e:
            why = f"resposta estranha: {e}"
        return self.answer({"error": why}, status=400) if why else self.answer({"ok": True})


def keep(p, who, a):
    """Writes one answer down; returns what is missing in it, or None."""
    t = next((t for t in p.pieces if t["code"] == a["code"]), None)
    if t is None:
        return "esta gravação não existe"
    if who == 3:
        d = next((d for d in disputes(p) if d[0]["code"] == a["code"]), None)
        if d is None:
            return "aqui os dois concordam"
        for k in d[1]:
            if a.get("sounds", {}).get(k, {}).get("a") not in ANSWERS:
                return f"falta decidir {k}"
        for k in d[2]:
            if a.get("links", {}).get(k) not in TOUCHES:
                return f"falta decidir as palavras {k} e {int(k) + 1}"
        row = {"code": t["code"], "sounds": {k: a["sounds"][k] for k in d[1]}, "links": {k: a["links"][k] for k in d[2]}}
    else:
        why = check_answer(t, a)
        if why:
            return why
        row = {"code": t["code"], "sounds": a["sounds"], "links": a.get("links", {}), "clear": a["clear"]}
    os.makedirs(p.path("marcas"), exist_ok=True)
    with open(p.path("marcas", f"{who}.jsonl"), "a", encoding="utf8", newline="\n") as f:
        f.write(json.dumps(row, ensure_ascii=False) + "\n")
    return None


def serve(p, who):
    """The server and the address of its page; nobody outside this computer can reach it."""
    page = type("Mine", (Page,), {"pilot": p, "who": who, "key": secrets.token_urlsafe(12)})
    s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), page)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return s, f"http://127.0.0.1:{s.server_port}/{page.key}/"


# ---------------------------------------------------------------------------------- what the app said

def export(p, part):
    """What the bench of the app reads, and where its answer goes. The sound is copied, because Java wants a folder; it stays inside of the pilot, where
    whoever leaves takes the copy along."""
    if part not in ("exam", "tune"):
        raise Stop("A lista é do exame (exam) ou do ajuste (tune).")
    out = p.path(COPIES, part)
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, MARKER), "w", encoding="utf8") as f:
        json.dump(p.about, f)
    with open(os.path.join(out, "list.jsonl"), "w", encoding="utf8", newline="\n") as f:
        for t in p.of(part):
            shutil.copyfile(p.path("som", t["code"] + ".wav"), os.path.join(out, t["code"] + ".wav"))
            f.write(json.dumps({"id": t["code"], "wav": t["code"] + ".wav", "text": t["text"], "kind": "pilot", "talk": t["track"] == "B"}, ensure_ascii=False) + "\n")
    p.note(f"lista do {'exame' if part == 'exam' else 'ajuste'} feita para o app")
    print(f"{len(p.of(part))} trechos em {out}. A resposta do app fica na mesma pasta, em heard.jsonl.")
    return out


def told(p, file, part):
    """code -> what the app said of each question: a sound marked or not, two words apart or not; None where it said nothing at all."""
    rows = {}
    with open(file, encoding="utf8") as f:
        for l in f:
            r = json.loads(l)
            rows[r["id"]] = r
    out = {}
    for t in p.of(part):
        r = rows.get(t["code"])
        if r is None:
            raise Stop(f"O app não avaliou {t['code']}: a lista não é a deste piloto, ou está incompleta.")
        words, asked, links = questions(t["text"])
        said = None if r.get("why") or len(r["words"]) != len(words) else r["words"]
        s, l = {}, {}
        for q in asked:
            w = said[q["word"]] if said else None
            # A word without a score is shown and was not judged: unknown words, and in free talk the little ones that everybody blurs (InPassing.kt).
            got = [x.split() for x in w["sounds"]] if w and w.get("score", 0) is not None else []
            spot = place(words[q["word"]], int(q["id"].split(".")[1]), [x[0] for x in got])
            added = {int(x.split()[0]) for x in (w or {}).get("added") or []}
            # A word that the app took in another accepted way, or without that sound, was judged, and nothing was marked.
            s[q["id"]] = {"judged": bool(got), "marked": spot is not None and not got[spot][2].startswith("GOOD"), "grew": spot is not None and spot in added}
            if q["family"] in (r.get("second") or []):
                # The judge that only counts in the app (P1-06) sits the same exam, about the difficulties in which it has a say.
                other = dict(x.split() for x in (w or {}).get("second") or [])
                s[q["id"]]["second"] = {"judged": bool(got) and (spot is None or str(spot) in other), "marked": spot is not None and other.get(str(spot)) == "marked"}
        for k in links:
            v = said[k].get("link") if said else None
            # Where two words cannot touch, as in "big house", the app has nothing to say, and nothing is held against it.
            l[str(k)] = {"asked": k in r.get("links", []), "judged": v is not None, "apart": v == "APART"}
        out[t["code"]] = {"sounds": s, "links": l}
    return out


def place(word, i, got):
    """Where the app has sound [i] of the dictionary's way of saying a word."""
    want = [MERGE.get(q, q) for q, _ in sounds(word)]
    n, m = len(want), len(got)
    d = [[0] * (m + 1) for _ in range(n + 1)]
    for a in range(1, n + 1):
        for b in range(1, m + 1):
            d[a][b] = d[a - 1][b - 1] + 1 if want[a - 1] == got[b - 1] else max(d[a - 1][b], d[a][b - 1])
    a, b = n, m
    while a and b:
        if want[a - 1] == got[b - 1]:
            a, b = a - 1, b - 1
            if a == i:
                return b
        elif d[a - 1][b] >= d[a][b - 1]:
            a -= 1
        else:
            b -= 1
    return None


# ---------------------------------------------------------------------------------- counting

# After the name of a difficulty: what the second judge made of it.
SECOND = "/2"


def kappa(pairs):
    """Cohen's kappa of two people who gave each of these things a name; None when there is nothing to compare."""
    n = len(pairs)
    if not n:
        return None
    same = sum(a == b for a, b in pairs) / n
    one, two = (collections.Counter(x) for x in zip(*pairs))
    luck = sum(one[k] * two[k] for k in one) / n / n
    return 1.0 if luck == 1 else (same - luck) / (1 - luck)


def label(a):
    return {"trocado": "errado", "faltou": "errado"}.get(a, a)


def agreement(p, part):
    """(family, track) -> kappa of the two before the third had a say, and in how many cases."""
    one, two = p.marks(1), p.marks(2)
    pairs = collections.defaultdict(list)
    for t in p.of(part):
        a, b = one.get(t["code"]), two.get(t["code"])
        if not a or not b:
            continue
        _, asked, links = questions(t["text"])
        for q in asked:
            x, y = label(a["sounds"][q["id"]]["a"]), label(b["sounds"][q["id"]]["a"])
            pairs[q["family"], t["track"]].append((x, y))
            if q["grows"]:
                pairs["snd.extra_vowel", t["track"]].append((x == "vogal", y == "vogal"))
        for k in links:
            pairs["mel.link", t["track"]].append((a["links"][str(k)], b["links"][str(k)]))
    return {k: (kappa(v), len(v)) for k, v in pairs.items()}


def truth(p, t):
    """The answer both gave, or the one the third gave where they did not; None while something is missing."""
    a, b, c = (p.marks(w).get(t["code"]) for w in (1, 2, 3))
    if not a or not b:
        return None
    s, l = clash(a, b)
    if (s or l) and not c:
        return None
    return {"sounds": {**a["sounds"], **{k: c["sounds"][k] for k in s}}, "links": {**a["links"], **{k: c["links"][k] for k in l}}}


def cases(p, file, part):
    """(family, track, person, truly wrong, judged, marked) of every question that somebody could answer."""
    app = told(p, file, part)
    for t in p.of(part):
        v = truth(p, t)
        if v is None:
            raise Stop("Ainda faltam marcas: pilot.py status")
        _, asked, links = questions(t["text"])
        for q in asked:
            a, x = v["sounds"][q["id"]]["a"], app[t["code"]]["sounds"][q["id"]]
            if a != "duvida":
                yield q["family"], t["track"], t["person"], a in ("trocado", "faltou"), x["judged"], x["marked"]
                if "second" in x:
                    yield q["family"] + SECOND, t["track"], t["person"], a in ("trocado", "faltou"), x["second"]["judged"], x["second"]["marked"]
                if q["grows"]:
                    yield "snd.extra_vowel", t["track"], t["person"], a == "vogal", x["judged"], x["grew"]
        for k in links:
            a, x = v["links"][str(k)], app[t["code"]]["links"][str(k)]
            if a != "duvida" and x["asked"]:
                # A stop between two ideas is good English: whoever calls it a missed link is wrong.
                yield "mel.link", t["track"], t["person"], a == "pausa", x["judged"], x["apart"]


def percent(a, b):
    return None if b == 0 else round(100 * a / b, 1)


def measures(n):
    """[n]: tp, fp, fn, tn, wrong sounds without an answer, fine ones without an answer."""
    tp, fp, fn, tn, lost, quiet = n
    return {"precision": percent(tp, tp + fp), "found": percent(tp, tp + fn + lost), "false": percent(fp, fp + tn + quiet), "coverage": percent(tp + fp + fn + tn, sum(n))}


def table(p, file, part, draws=1000):
    """AND-07 for each sound and each way of speaking, with intervals that draw people and not sounds."""
    by = collections.defaultdict(lambda: collections.defaultdict(lambda: [0] * 6))
    for f, track, who, wrong, judged, marked in cases(p, file, part):
        by[f, track][who][(4 if wrong else 5) if not judged else (0 if marked else 2) if wrong else (1 if marked else 3)] += 1
    k = agreement(p, part)
    rng, out = random.Random(1), {}
    for (f, track), people in sorted(by.items()):
        n = [sum(v[i] for v in people.values()) for i in range(6)]
        m, spread = measures(n), collections.defaultdict(list)
        names = sorted(people)
        for _ in range(draws):
            some = [people[rng.choice(names)] for _ in names]
            for key, v in measures([sum(s[i] for s in some) for i in range(6)]).items():
                if v is not None:
                    spread[key].append(v)
        wrong, same = n[0] + n[2] + n[4], k.get((f.removesuffix(SECOND), track), (None, 0))[0]
        links = f == "mel.link"
        if wrong < LEAST:
            verdict = "sem dados"
        elif same is None or same < KAPPA:
            verdict = "quem ouviu não concorda"
        elif links:
            verdict = "passa" if (m["found"] or 0) >= 80 and (m["false"] if m["false"] is not None else 100) <= 3 else "não passa"
        else:
            verdict = "passa" if (m["precision"] or 0) >= PRECISION and (m["found"] or 0) >= FOUND and (m["false"] if m["false"] is not None else 100) <= FALSE and (m["coverage"] or 0) >= COVER else "não passa"
        out[f"{f} {track}"] = {
            "track": "leitura" if track == "A" else "fala livre", "people": len(people), "cases": sum(n), "wrong": wrong, "tp fp fn tn": n[:4], "without an answer": n[4] + n[5], "kappa": None if same is None else round(same, 2),
            # Under twenty cases a percentage says more about luck than about the app.
            **{key: ([v] + (lambda s: [s[int(.025 * len(s))], s[min(len(s) - 1, int(.975 * len(s)))]])(sorted(spread[key])) if v is not None and wrong >= LEAST else None) for key, v in m.items()}, "verdict": verdict,
        }
    return out


def show(t):
    cell = lambda v: "sem dados" if v is None else f"{v[0]:.0f}% [{v[1]:.0f} {v[2]:.0f}]"  # noqa: E731
    print("| Som | Fala | Pessoas | Casos | Desvios | VP FP FN VN | Sem resposta | kappa | Precisão | Detecção | Alarmes falsos | Cobertura | |")
    print("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for name, r in t.items():
        print(f"| {name.split()[0]} | {r['track']} | {r['people']} | {r['cases']} | {r['wrong']} | {' '.join(map(str, r['tp fp fn tn']))} | {r['without an answer']} | {'—' if r['kappa'] is None else r['kappa']} | "
              f"{cell(r['precision'])} | {cell(r['found'])} | {cell(r['false'])} | {cell(r['coverage'])} | {r['verdict']} |")
    if any(name.split()[0].endswith(SECOND) for name in t):
        print(f"\nOs sons com {SECOND} no nome são do segundo juiz (P1-06), que ouviu as mesmas gravações, nesta mesma vez.")


def missing(p, judge=None):
    """What the protocol asks for and is not there yet."""
    here = {k: v for k, v in p.people.items() if "removed" not in v}
    exam, tune = ([k for k, v in here.items() if v["part"] == x] for x in ("exam", "tune"))
    out = []
    say = lambda have, want, what: out.append(f"{what}: {have} de {want}") if have < want else None  # noqa: E731
    say(len(exam), PEOPLE["exam"], "pessoas no exame")
    say(len({here[k]["region"] for k in exam}), PEOPLE["regions"], "regiões no exame")
    say(sum(here[k]["sex"] == "f" for k in exam), PEOPLE["sex"], "mulheres no exame")
    say(sum(here[k]["sex"] == "m" for k in exam), PEOPLE["sex"], "homens no exame")
    say(len(p.of("exam")), PEOPLE["pieces"], "trechos no exame")
    few = [k for k in exam if sum(t["person"] == k for t in p.pieces) < PEOPLE["each"]]
    if few:
        out.append(f"menos de {PEOPLE['each']} trechos: {', '.join(few)}")
    say(len(tune), PEOPLE["tune"], "pessoas no ajuste")
    say(len(p.of("tune")), PEOPLE["tune pieces"], "trechos no ajuste")
    for w in (1, 2):
        done = p.marks(w)
        left = sum(t["code"] not in done for t in p.pieces)
        if left:
            out.append(f"quem ouve nº {w} ainda tem {left} trechos")
    open_ = sum(not d[5] for d in disputes(p))
    if open_:
        out.append(f"a terceira pessoa ainda tem {open_} trechos para decidir")
    if judge and fingerprint(judge) != p.about["judge"]["sha256"]:
        out.append("o juiz de hoje não é o que foi congelado quando o piloto começou")
    return out


def exam_held(p):
    m = re.search(r"^(\S+) EXAME FEITO (\w+)", p.diary(), re.M)
    return (m[1], m[2]) if m else None


def exam(p, file, judge):
    """Once. The diary remembers it even when the result was deleted."""
    done = exam_held(p)
    if done or os.path.exists(p.path("contas", "exame.json")):
        raise Stop(f"Este exame já foi feito{' em ' + done[0] if done else ''}. O resultado está em contas/exame.json. Fazer de novo transformaria o exame em ajuste; para outro juiz é preciso gravar outras pessoas.")
    left = missing(p, judge)
    if left:
        raise Stop("O exame só acontece uma vez, e ainda falta:\n  " + "\n  ".join(left))
    t = table(p, file, "exam")
    mark = hashlib.sha256(json.dumps(sorted([x["code"], x["sha256"], truth(p, x)] for x in p.of("exam")), sort_keys=True).encode()).hexdigest()[:16]
    clear = collections.Counter(p.marks(w)[x["code"]]["clear"] for x in p.of("exam") for w in (1, 2))
    p.about["report"] = today().isoformat()
    p.save()
    p.write("contas/exame.json", {"when": today().isoformat(), "judge": p.about["judge"], "exam": mark, "people": sum(v.get("part") == "exam" for v in p.people.values()), "pieces": len(p.of("exam")), "understood at once": dict(clear), "table": t})
    p.note(f"EXAME FEITO {mark}")
    show(t)
    passed = [k for k, v in t.items() if v["verdict"] == "passa"]
    print(f"\nPassaram: {', '.join(passed) or 'nenhum'}. O que não passou continua no app como treino, sem diagnóstico.\nAs gravações têm de ser apagadas até {p.due().isoformat()}: pilot.py expire")
    return t


# ---------------------------------------------------------------------------------- forgetting

def wipe(path):
    """Written over before it is deleted. On a disk with a password that is a second lock, and not the first."""
    if os.path.exists(path):
        n = os.path.getsize(path)
        with open(path, "r+b") as f:
            f.write(b"\0" * n)
            f.flush()
            os.fsync(f.fileno())
        os.remove(path)


def wipe_copies(p):
    """What was laid out for the app is made again in a minute, and is the easiest thing to forget."""
    for d, _, files in os.walk(p.path(COPIES)):
        for f in files:
            wipe(os.path.join(d, f))
    shutil.rmtree(p.path(COPIES), ignore_errors=True)


def remove(p, who, code):
    about = p.people.get(who)
    if about is None or "removed" in about:
        raise Stop(f"{who} não está no piloto.")
    if not secrets.compare_digest(about["code"], hashlib.sha256(f"{who} {code.upper()}".encode()).hexdigest()):
        raise Stop("O código não é o desta pessoa. Está no papel que ela recebeu.")
    mine = {t["code"] for t in p.pieces if t["person"] == who}
    for c in mine:
        wipe(p.path("som", c + ".wav"))
    wipe_copies(p)
    p.pieces = [t for t in p.pieces if t["person"] != who]
    p.people[who] = {"removed": today().isoformat()}
    for w in (1, 2, 3):
        rows = p.lines(f"marcas/{w}.jsonl")
        if rows:
            p.write(f"marcas/{w}.jsonl", [r for r in rows if r["code"] not in mine])
    p.save()
    p.note(f"{who} pediu para sair; {len(mine)} gravações e as marcas delas foram apagadas")
    left = traces(p, mine | {f"{who}-"})
    if left:
        raise Stop("Ainda há rastros em: " + ", ".join(left))
    print(f"{who}: {len(mine)} gravações apagadas, com tudo o que se escreveu sobre elas. A lista para o app, se havia uma, tem de ser feita de novo: pilot.py list")
    return mine


def traces(p, names):
    """Every file of the pilot that still knows one of these names."""
    out = []
    for d, _, files in os.walk(p.home):
        for f in files:
            path = os.path.join(d, f)
            if any(n in f for n in names):
                out.append(f)
            elif not f.endswith(".wav"):
                with open(path, encoding="utf8") as x:
                    text = x.read()
                if any(n in text for n in names):
                    out.append(f)
    return out


def expire(p):
    d = p.due()
    if d is None:
        raise Stop("O relatório ainda não saiu: o prazo de 90 dias começa com ele.")
    if today() < d:
        raise Stop(f"Ainda faltam {(d - today()).days} dias. Quem quiser sair antes: pilot.py remove")
    n = len(p.pieces)
    for t in p.pieces:
        wipe(p.path("som", t["code"] + ".wav"))
    for w in (1, 2, 3):
        wipe(p.path("marcas", f"{w}.jsonl"))
    wipe_copies(p)
    names = {t["code"] for t in p.pieces}
    p.pieces = []
    p.people = {k: {"removed": today().isoformat()} for k in p.people}
    p.save()
    p.note(f"prazo vencido: {n} gravações e todas as marcas foram apagadas")
    left = traces(p, names) if names else []
    if left:
        raise Stop("Ainda há rastros em: " + ", ".join(left))
    print(f"{n} gravações apagadas. Ficam só os números do relatório, sem ninguém dentro.")


def status(p, judge=None):
    here = {k: v for k, v in p.people.items() if "removed" not in v}
    print(f"Começou em {p.about['began']}. Juiz: {p.about['judge']['name']} ({str(p.about['judge']['commit'])[:7]}).")
    for part, title in (("exam", "Exame"), ("tune", "Ajuste")):
        some = [k for k, v in here.items() if v["part"] == part]
        print(f"{title}: {len(some)} pessoas de {len({here[k]['region'] for k in some})} regiões, {len(p.of(part))} trechos ({sum(t['track'] == 'A' for t in p.of(part))} lidos, {sum(t['track'] == 'B' for t in p.of(part))} livres)")
    done = exam_held(p)
    left = missing(p, judge)
    print(f"O exame foi feito em {done[0]}. As gravações saem até {p.due().isoformat()}, daqui a {(p.due() - today()).days} dias." if done else "Falta para o exame:\n  " + "\n  ".join(left) if left else "Tudo pronto para o exame, que acontece uma vez.")
    return left


def agree(p):
    for part, title in (("exam", "Exame"), ("tune", "Ajuste")):
        for (f, track), (k, n) in sorted(agreement(p, part).items()):
            print(f"{title:7s} {f:18s} {'leitura' if track == 'A' else 'livre':8s} {n:5d} casos, kappa {'—' if k is None else f'{k:.2f}'}{'' if k is not None and k >= KAPPA else '  abaixo de 0,60: sai da conta'}")


def answer(p, part, given):
    """What the app made of the recordings: beside the list, if nobody says otherwise."""
    return given[0] if given else p.path(COPIES, part, "heard.jsonl")


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("what", choices="new person bring mark decide list agree tune exam remove expire status".split())
    a.add_argument("folder")
    a.add_argument("rest", nargs="*")
    for o in ("--part", "--region", "--age", "--sex", "--level", "--years", "--signed", "--text"):
        a.add_argument(o)
    a.add_argument("--judge", default=os.path.join(ROOT, "android", "tools", "lab", "data", "judge.json"))
    a.add_argument("--noise", action="store_true")
    a = a.parse_args()
    if a.what == "new":
        return new(a.folder, a.judge)
    p = Pilot(a.folder)
    if a.what in ("status", "remove", "expire"):
        return {"status": lambda: status(p, a.judge), "remove": lambda: remove(p, *a.rest), "expire": lambda: expire(p)}[a.what]()
    p.in_time()
    if a.what == "person":
        return person(p, a.part, a.region, a.age or "", a.sex, a.level, a.years or 0, a.signed or "")
    if a.what == "bring":
        return print(bring(p, a.rest[0], a.rest[1], a.rest[2], a.text, a.noise), "guardado")
    if a.what in ("mark", "decide"):
        s, at = serve(p, 3 if a.what == "decide" else int(a.rest[0]))
        print(f"Abra neste computador: {at}\nPara terminar, feche esta janela ou aperte Ctrl+C. O que foi respondido já está guardado.")
        try:
            threading.Event().wait()
        except KeyboardInterrupt:
            s.shutdown()
        return None
    if a.what == "list":
        return export(p, *a.rest)
    if a.what == "agree":
        return agree(p)
    if a.what == "tune":
        return show(table(p, answer(p, "tune", a.rest), "tune"))
    return exam(p, answer(p, "exam", a.rest), a.judge)


if __name__ == "__main__":
    main()
