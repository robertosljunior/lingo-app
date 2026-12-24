"""Real mistakes of learners: the interviews of the NICT JLE Corpus as pairs of what was said and how it should have been.

    python jle.py <out folder> [NICT_JLE_4.1.zip]

Without the zip it downloads it (7 MB). Needs only the standard library. Writes

  train.tsv, choose.tsv, exam.tsv   said TAB right TAB kinds TAB interview TAB level (1 to 9). Kind "ok": nothing to correct,
                                    both sides are the same, and it has to come back as it is.
  exam/grammar_talk.tsv             400 sentences of the exam with one to three mistakes, in the format of GrammarBench:
                                    java -Dlingo.assets=<assets> -cp "bench/*" app.lingo.core.bench.GrammarBench
                                    <encoder> <decoder> <out folder>/exam      (from the folder android/core)

167 interviews have corrections. In the order of their file names, every fifth one (the 1st, 6th, 11th ...) is for the exam and
the ones after those are for choosing between trainings; a person is in one file only. The learners are Japanese: articles,
plurals and prepositions as Brazilians miss them, but no "I have 30 years" and few missing subjects.

The right sentence takes the outermost correction where corrections contain others. Fillers, repeats, restarts, cut-off words
and laughter are out of both sides. Sentences with a hole are left out: something nobody understood, or a Japanese word.
Hidden names become ordinary ones, the same all through an interview.

NICT JLE Corpus 4.1, National Institute of Information and Communications Technology (E. Izumi, K. Uchimoto, H. Isahara),
https://alaginrc.nict.go.jp/nict_jle/index_E.html, CC BY-SA 3.0. These files are made from it, so whoever passes them on
has to name the source and keep that licence. Keep them out of the repository.
"""
import collections
import difflib
import hashlib
import os
import random
import re
import sys
import urllib.request
import zipfile

URL, CODE = "https://alaginrc.nict.go.jp/nict_jle/src/NICT_JLE_4.1.zip", "d1dfa52b9c834eb1cc705ddc1bd51d5aaf91a80ad161864549591c9f05252014"
PEOPLE = "Tom Anna Peter Julia Mark Laura Daniel Emma Paul Lucy Brian Helen Kevin Sarah Eric Alice Simon Carol Adam Nina".split()
PLACES = "Boston Leeds Dublin Chicago Oxford Denver Cardiff Seattle Bristol Dallas York Miami Glasgow Austin Brighton Toronto Sydney Memphis Cambridge Houston".split()
FIRMS = "Northgate Bluestone Silverline Westbrook Greenfield".split()
KINDS = dict(at="article", n_num="singular or plural", v_tns="tense", prp_lxc1="preposition", prp_lxc2="preposition", v_lxc="which verb", n_lxc="which noun", v_agr="he work, they is",
             o_lxc="other words", pn_lxc="pronoun", aj_lxc="which adjective", v_cmp="what follows the verb", av_lxc="which adverb", con_lxc="which connection", mo_lxc="can, will, do", v_fml="form of the verb",
             o_odr="order", v_fin="verb without a form", av_pst="place of the adverb", o_uk="said in another way", n_cs="whose", v_vo="active or passive", pn_agr="he or she", v_asp="have done, be doing",
             n_cnt="cannot be counted", o_je="Japanese English", prp_cmp="after the preposition", rel_lxc="who, which, that", v_ng="negation", v_qst="question")

OUT = re.compile(r"<(F|R\??|SC\??|CO|nvs)>(?:(?!<(?:F|R\??|SC\??|CO|nvs)>).)*?</\1>")  # innermost first
PLAIN = re.compile(r"</?(?:OL|laughter|\.\.?|\?)>")
TAG = re.compile(r"<(/?)([\w?.]+)([^>]*)>")
HOLE = "\x01"


def names(text: str, seen: dict) -> str:
    """Hidden names (XXX02) become ordinary ones that fit the words around them."""
    def pick(m):
        kind, who = m.group("kind") or "", m.group("who")
        if who not in seen:
            before = re.sub(r"<[^>]*>", " ", text[max(0, m.start() - 60):m.start()]).lower().split()[-1:]
            after = re.sub(r"<[^>]*>", " ", text[m.end():m.end() + 60]).lower().split()[:1]
            place = before and before[0] in ("in", "from", "to", "near", "around", "at", "of", "between", "live", "through") or after and after[0].strip(".,?") in (
                "city", "line", "station", "prefecture", "ward", "area", "river", "town", "dialect", "university")
            pool = FIRMS if kind.startswith("company") else PEOPLE if "'s name" in kind else PLACES if place or kind.startswith("school") else PEOPLE
            seen[who] = next((n for n in pool if n not in seen.values()), pool[0])
        return seen[who]
    text = re.sub(r'<H pn="(?P<kind>[^"]*)">(?P<who>[^<]*)</H>', pick, text)
    return re.sub(r"(?P<kind>)(?P<who>XXX\d+)", pick, text)


def turns(raw: str):
    """What the learner said, turn by turn, with only the corrections left in it."""
    seen: dict = {}
    for b in re.findall(r"<B>(.*?)</B>", raw, re.S):
        t = names(re.sub(r"\s+", " ", b), seen)
        while True:
            u = OUT.sub(" ", t)
            if u == t:
                break
            t = u
        t = re.sub(r"<JP>\s*</JP>", " ", t)
        t = re.sub(r"<JP>.*?</JP>|<\?\?>.*?</\?\?>|<o_uit[^>]*>.*?</o_uit>", HOLE, t)
        t = PLAIN.sub(" ", t)
        t = re.sub(r'<cap [^>]*?crr="([^"]*)"[^>]*>.*?</cap>', r"\1", t)  # nobody can hear a capital letter
        yield re.sub(r"\b(Mr|Mrs|Ms|Mt|Dr|St)\.", r"\1", t).replace('" ', " ").replace(' "', " ") if '"' not in re.sub(r"<[^>]*>", "", t) else re.sub(r'"(?![^<]*>)', "", t)


def both(t: str):
    """What was said, how it should have been, and the kinds of the mistakes. None when the corrections do not close."""
    said, right, kinds, stack, i = "", "", [], [], 0
    for m in TAG.finditer(t):
        said += t[i:m.start()]
        if not any(s[1] is not None for s in stack):
            right += t[i:m.start()]
        i = m.end()
        if not m.group(1):
            c = re.search(r'crr="([^"]*)"', m.group(3))
            stack.append((m.group(2), c.group(1) if c else None))
            continue
        if not stack or stack[-1][0] != m.group(2):
            return None
        kind, correction = stack.pop()
        if not any(s[1] is not None for s in stack):
            if correction is not None:
                right += " " + correction + " "
            kinds.append(kind)
    return None if stack else (said + t[i:], right + t[i:], kinds)


LETTERS = re.compile(r"\b(?:O K|T V|P C|P M|A M|J R|U S A|U K|U S|D V D|C D|A T M|V T R|S S T|B B C|C N N|N H K|V O A|L D P|C C|S F|P R|E T|M D|N E C|C P A|H R)s?\b")
# Slips of the pen in the corrections, which nobody should learn.
TYPED = dict(x.split(":") for x in """mathmatics:mathematics heared:heard indivisualistic:individualistic everthing:everything wereusing:were^using driging:drinking
countires:countries tounching:touching gettint:getting palying:playing emplyee:employee visitng:visiting returened:returned returen:return suppoting:supporting
paracticed:practiced shose:shoes enegies:energies shold:should picthres:pictures comsumable:consumable snowboading:snowboarding somehwere:somewhere happend:happened
typewrieter:typewriter volunterr:volunteer stdents:students toroubles:troubles nexy:next goobye:goodbye guitting:quitting nieghbors:neighbors surpurising:surprising
coorperates:cooperates volleryball:volleyball alchoholic:alcoholic atomosphere:atmosphere stting:sitting appopintment:appointment sprit:spirit renstaurants:restaurants
electoric:electric playin:playing quitted:quit breeded:bred indivisual:individual causual:casual beause:because""".split())


def neat(v: str) -> str:
    v = re.sub(r"\s+", " ", v).strip()
    v = LETTERS.sub(lambda m: m.group().replace(" ", ""), v)
    v = re.sub(r"[a-z]{4,}", lambda m: TYPED.get(m.group(), m.group()).replace("^", " "), v)
    v = re.sub(r"\s+([,.?!']|n't\b)", r"\1", v)
    v = re.sub(r",(?=[,.?!])|(?<=[,.?!]),", "", v)
    v = re.sub(r"([.?!])[.?!]+", r"\1", re.sub(r"^[,. ?!-]+", "", v)).rstrip(", ")
    return v[:1].upper() + v[1:]


def words(s: str) -> list[str]:
    return re.findall(r"[a-z0-9]+(?:'[a-z]+)*", s.lower())  # as SpokenGrammar.words


def pieces(said: str, right: str):
    """The pieces of what was said that must be gone afterwards, each with a word to either side. None when one cannot be told."""
    a, b, out = words(said), words(right), []
    whole = f" {' '.join(b)} "
    for op, i, j, _, _ in difflib.SequenceMatcher(None, a, b, autojunk=False).get_opcodes():
        if op == "equal":
            continue
        i, j = max(0, i - 1), min(len(a), j + 1)
        while f" {' '.join(a[i:j])} " in whole:
            if i == 0 and j == len(a) or j - i > 5:
                return None
            i, j = max(0, i - 1), min(len(a), j + 1)
        out.append(" ".join(a[i:j]))
    return list(dict.fromkeys(out)) or None


def main():
    out = sys.argv[1]
    os.makedirs(os.path.join(out, "exam"), exist_ok=True)
    path = sys.argv[2] if len(sys.argv) > 2 else os.path.join(out, "NICT_JLE_4.1.zip")
    if not os.path.exists(path):
        with urllib.request.urlopen(urllib.request.Request(URL, headers={"User-Agent": "python-urllib"}), timeout=300) as r, open(path, "wb") as f:
            f.write(r.read())
    with open(path, "rb") as f:
        if hashlib.sha256(f.read()).hexdigest() != CODE:
            print("this is not the zip these numbers were made with")
    z = zipfile.ZipFile(path)
    files = sorted(n for n in z.namelist() if "LearnerErrortagged" in n and n.endswith(".txt"))
    rows, left = collections.defaultdict(list), collections.Counter()
    for k, name in enumerate(files):
        part = "exam" if k % 5 == 0 else "choose" if k % 5 == 1 else "train"
        raw = z.read(name).decode("cp932", "replace")
        level = (re.search(r"<SST_level>(\d)", raw) or [0, "0"])[1]
        for t in turns(raw):
            for s in re.split(r"(?<=[.?!])\s+(?![^<]*>)", t):
                if not re.search(r"[A-Za-z]", re.sub(r"<[^>]*>", "", s)):
                    continue
                pair = both(s)
                if HOLE in s or pair is None:
                    left["with a hole" if HOLE in s else "with corrections that do not close"] += 1
                    continue
                said, right, kinds = neat(pair[0]), neat(pair[1]), pair[2]
                n = len(words(said))
                same = words(said) == words(right)
                if not 3 <= n <= 24 or not 2 <= len(words(right)) <= 30:
                    left["too short or too long"] += 1
                elif re.search(r"[^A-Za-z' ,.?!-]", said + right):
                    left["with letters that nobody says"] += 1
                elif said[-1] not in ".?!":
                    left["not finished"] += 1
                elif kinds and same:
                    left["corrected only on paper"] += 1
                elif not same and difflib.SequenceMatcher(None, words(said), words(right), autojunk=False).ratio() < .5:
                    left["said in a completely different way"] += 1
                else:
                    rows[part].append((said, said if same else right, "ok" if same else ",".join(dict.fromkeys(kinds)), os.path.basename(name)[:-4], level))
    held = set()  # the exam comes first: what is in it is nowhere else
    for part in ("exam", "choose", "train"):
        now = {r[0].lower(): r for r in reversed(rows[part]) if r[0].lower() not in held}
        kept = [r for r in rows[part] if now.get(r[0].lower()) is r]
        held |= set(now)
        with open(os.path.join(out, part + ".tsv"), "w", encoding="utf8", newline="\n") as f:
            f.writelines("\t".join(r) + "\n" for r in kept)
        rows[part] = kept
        wrong = [r for r in kept if r[2] != "ok"]
        print(f"{part:7s} {len({r[3] for r in kept}):3d} interviews, {len(wrong):5d} sentences with mistakes, {len(kept) - len(wrong):5d} right ones")
    print("left out:", ", ".join(f"{n} {what}" for what, n in left.most_common()))
    kinds = collections.Counter(KINDS.get(k, k) for part in rows for r in rows[part] for k in r[2].split(",") if k != "ok")
    print("kinds:", ", ".join(f"{k} {n}" for k, n in kinds.most_common(16)))
    exam = []
    for r in rows["exam"]:
        if r[2] != "ok" and 4 <= len(words(r[0])) <= 16:
            p = pieces(r[0], r[1])
            if p and len(p) <= 3:
                exam.append((r[0], r[1], ";".join(p)))
    random.Random(1).shuffle(exam)
    with open(os.path.join(out, "exam", "grammar_talk.tsv"), "w", encoding="utf8", newline="\n") as f:
        f.write("# NICT JLE Corpus 4.1, CC BY-SA 3.0, made by jle.py from the interviews held back for the exam\n")
        f.writelines("\t".join(r) + "\n" for r in exam[:400])
    print(f"exam/grammar_talk.tsv: {min(400, len(exam))} of {len(exam)} sentences, {sum(len(r[2].split(';')) for r in exam[:400])} mistakes")


if __name__ == "__main__":
    main()
