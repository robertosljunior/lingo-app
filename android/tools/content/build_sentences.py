"""Builds app/src/main/assets/sentences.bin: natural English sentences with a Portuguese translation.

usage: python build_sentences.py <tatoeba dir> <lexicon.bin> <out sentences.bin>

Source: Tatoeba (CC BY 2.0 FR). Only sentences written by self-declared native speakers of English
and translated by native speakers of Portuguese are used. One line per sentence:
    level TAB kid TAB phones TAB phones2 TAB tags TAB english TAB portuguese
level 1..5 (A1..C1); kid 1 when suitable for a child; phones / phones2 are bit masks (hex) of the
sounds present at least once / twice, so the app can find practice for any sound instantly.
"""
import bz2
import collections
import gzip
import random
import re
import sys
import tarfile

SOUNDS = 37
MERGE = {37: 0, 38: 28}  # AO -> AA, ZH -> SH (see build_lexicon.py)

BLOCK = set("""
kill killed killing killer murder murdered murderer suicide rape raped raping sex sexy sexual naked nude porn prostitute whore bitch bastard
fuck fucking fucked shit shitty damn goddamn ass asshole crap piss pissed dick cock pussy slut drug drugs cocaine heroin weed marijuana
terrorist terrorism bomb bombs nazi hitler hell corpse corpses torture tortured hanged execution executed slave slaves slavery gun guns
shoot shot stab stabbed blood bloody dead die died dies dying death drunk drunken vodka condom abortion pregnant breast breasts
penis vagina masturbate orgasm lover lovers mistress virgin gay lesbian homosexual racist racism jew jews muslim muslims islam christian
christians god jesus allah satan devil trump obama putin israel palestine gaza communist communism fascist war wars invade invaded
stupid idiot idiots moron dumb ugly fat hate hates hated cancer tumor beaten slap slapped spank widow funeral grave buried cemetery
esperanto tatoeba cunt jerk scumbag retard retarded fool fools toilet diarrhea vomit vomited poop pee fart farted
""".split())
KID_BLOCK = set("""
beer wine alcohol whiskey cigarette cigarettes smoke smoking smoked smoker bar pub divorce divorced marry married marriage wedding wife
husband boyfriend girlfriend kiss kissed kissing date dating love loved lawyer court prison jail arrested police steal stole stolen thief
robbed tax taxes salary mortgage loan debt pain hospital surgery ill sick fight fighting fought lie lied liar cheat cheated wound wounded
bet gamble gambling poker afraid scared fear lonely cry crying cried depressed angry
""".split())
# Word lists miss plurals and other forms, so the worst topics are matched by stem.
BLOCK_STEM = re.compile(r"^(weapon|terroris|murder|suicid|nazi|shit|fuck|porn|drugg|horny|rapist|sexual|prostitut|hostage|strangl|massacre|genocid|assassin|corpse|tortur)")
KID_STEM = re.compile(r"^(convict|theft|soldier|army|armies|troop|militar|terror|deceas|crim|robber|weep|bomb|explod|explos|poison|violen|attack|victim|prison|jail|damn|knife|knives)")
NAMES = set("tom mary john alice bob jim jane bill ken yoko sami layla ziri skura yanni mennad ali nancy susan betty george fadil dan linda marie peter paul lucy".split())

TAGS = [
    ("present_perfect", r"\b(have|has|haven't|hasn't|i've|you've|we've|they've|he's|she's)( (?:never|ever|already|just|always|not|you|they|we|he|she|it))? (been|done|gone|seen|had|made|taken|given|eaten|written|spoken|known|lived|worked|finished|started|visited|heard|lost|found|bought|met|read|told|forgotten|decided|changed|become|come|left|broken)\b"),
    ("past_simple", r"\b(went|saw|bought|ate|took|made|came|got|gave|found|told|said|thought|knew|left|met|ran|wrote|spoke|slept|felt|kept|brought|taught|caught|drove|flew|grew|broke|chose|forgot|yesterday|ago|last (?:night|week|year|month))\b"),
    ("past_ed", r"\b(?!need|feed|speed|seed|weed|bleed|breed|exceed|proceed|succeed|indeed|hundred|bed|red|shed|wed|led|fed|sled)[a-z]{2,}ed\b"),
    ("question_do", r"^(do|does|did|don't|doesn't|didn't)\b|^(what|where|when|why|how|who|which)\b.*\b(do|does|did)\b"),
    ("question_be", r"^(is|are|was|were|am|isn't|aren't|wasn't|weren't)\b|^(what|where|when|why|how|who|which)('s| is| are| was| were)\b"),
    ("modal", r"\b(can|could|should|must|might|may|can't|couldn't|shouldn't|mustn't)\b"),
    ("future", r"\b(will|won't|i'll|you'll|we'll|they'll|he'll|she'll|going to)\b"),
    ("conditional", r"\bif\b.*\b(will|would|could|might|can|'ll|'d)\b|\b(would|'d)\b.*\bif\b"),
    ("comparative", r"\b(than|the most|the best|the worst|better|worse|as \w+ as)\b"),
    ("gerund_inf", r"\b(want|need|like|love|hope|try|trying|plan|decide|decided|learn|forget|remember|start|stop|enjoy|finish|mind|avoid|keep|consider|suggest)s? (to \w+|\w+ing)\b"),
    ("third_person", r"\b(he|she|it|my (?:brother|sister|mother|father|son|daughter|friend|boss|teacher)) (?:always |never |usually |often |really )?(\w+[^s\W]s|has|goes|does|watches|teaches)\b"),
    ("article", r"\b(a|an)\b.*\bthe\b|\bthe\b.*\b(a|an)\b"),
    ("prep_time", r"\b(at (?:\w+ )?(?:o'clock|night|noon|midnight|one|two|three|four|five|six|seven|eight|nine|ten)|on (?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|the weekend)|in (?:the (?:morning|afternoon|evening|summer|winter|spring|fall)|january|february|march|april|may|june|july|august|september|october|november|december))\b"),
    ("prep_place", r"\b(in|on|at|under|behind|between|next to|near|across from|in front of) (the|my|your|his|her|our|a|this|that)\b"),
    ("prep_verb", r"\b(depend\w* on|listen\w* to|wait\w* for|look\w* (?:for|at|after)|think\w* (?:of|about)|talk\w* (?:to|about)|belong\w* to|interested in|good at|afraid of|arriv\w* (?:at|in)|worried about|apologiz\w* for|thank\w* .* for)\b"),
    ("phrasal", r"\b(get up|wake up|give up|look forward|turn (?:on|off|up|down)|pick up|put on|take off|find out|grow up|set up|run out|come back|go out|hang out|figure out|show up|get along|calm down|sit down|stand up|check out|work out)\b"),
    ("there_is", r"\b(there(?:'s| is| are| was| were| isn't| aren't))\b"),
    ("negative", r"\b(don't|doesn't|didn't|isn't|aren't|wasn't|weren't|haven't|hasn't|won't|can't|never|nobody|nothing)\b"),
    ("request", r"^(could|would|can|will|may) (you|i|we)\b.*\?|\bplease\b"),
    ("relative", r"\b(who|that|which|where) (?:is|are|was|were|has|have|had|i|you|we|he|she|they|lives?|works?)\b"),
    ("passive", r"\b(is|are|was|were|been|be) (?:\w+ly )?(made|built|written|told|given|taken|called|known|used|sold|broken|found|held|invited|asked|cancelled|delayed|closed|located|designed)\b"),
]
TAGS = [(n, re.compile(p)) for n, p in TAGS]
TAG_CODE = {n: chr(97 + i) for i, (n, _) in enumerate(TAGS)}


def load_lexicon(path):
    lex = {}
    for l in gzip.open(path).read().decode().splitlines():
        w, z, p = l.split("\t")
        ph = [MERGE.get(ord(c) - 64, ord(c) - 64) for c in p.split("|")[0] if not c.isdigit()]
        lex[w] = ((ord(z) - 48) / 5, ph)
    return lex


def level_of(words, lex, tags):
    z = sorted(lex[w][0] for w in words)
    rare = z[0] * 0.6 + (z[1] if len(z) > 1 else z[0]) * 0.4
    n = len(words)
    s = 0
    s += 0 if rare >= 5.2 else 1 if rare >= 4.7 else 2 if rare >= 4.2 else 3 if rare >= 3.6 else 4
    s += 0 if n <= 6 else 0.6 if n <= 9 else 1.2 if n <= 12 else 1.8
    s += sum({"conditional": .8, "present_perfect": .7, "passive": .6, "relative": .5, "phrasal": .5, "gerund_inf": .2}.get(t, 0) for t in tags)
    return 1 if s < 0.7 else 2 if s < 1.7 else 3 if s < 2.9 else 4 if s < 4.1 else 5


def main():
    root, lexpath, out = sys.argv[1:4]
    lex = load_lexicon(lexpath)
    native = collections.defaultdict(set)
    with tarfile.open(root + "/user_languages.tar.bz2") as t:
        for l in t.extractfile(t.getmembers()[0]):
            c = l.decode("utf8", "ignore").rstrip("\n").split("\t")
            if len(c) >= 3 and c[1] == "5":
                native[c[0]].add(c[2])
    por = {}
    for l in bz2.open(root + "/por_sentences_detailed.tsv.bz2", "rt", encoding="utf8"):
        c = l.rstrip("\n").split("\t")
        if len(c) >= 4 and c[3] in native["por"] and 4 <= len(c[2]) <= 130:
            por[c[0]] = c[2]
    link = collections.defaultdict(list)
    for l in bz2.open(root + "/eng-por_links.tsv.bz2", "rt"):
        a, b = l.split()
        if b in por:
            link[a].append(b)
    ok_text = re.compile(r"^[A-Z][A-Za-z' ,\-]*[.?!]$")
    cands, skeletons = [], set()
    for l in bz2.open(root + "/eng_sentences_detailed.tsv.bz2", "rt", encoding="utf8"):
        c = l.rstrip("\n").split("\t")
        if len(c) < 4 or c[0] not in link or c[3] not in native["eng"]:
            continue
        s = c[2].replace("’", "'").strip()
        if not ok_text.match(s) or "  " in s:
            continue
        w = re.findall(r"[a-z]+(?:'[a-z]+)*", s.lower())
        if not 3 <= len(w) <= 15 or any(x in BLOCK or x in NAMES or x.split("'")[0] in NAMES for x in w):
            continue
        if any(BLOCK_STEM.match(x) for x in w):
            continue
        if any(x not in lex or lex[x][0] < 3.0 for x in w):
            continue
        # capitals inside the sentence are mostly names of people
        if any(t[0].isupper() and t.split("'")[0] not in OKCAP for t in re.findall(r"[A-Za-z']+", s)[1:]):
            continue
        sk = " ".join(w)
        if sk in skeletons:
            continue
        skeletons.add(sk)
        p = min((por[b] for b in link[c[0]]), key=lambda x: (abs(len(x) - len(s) * 1.05), x))
        tags = [n for n, r in TAGS if r.search(s.lower())]
        cnt = collections.Counter(x for y in w for x in lex[y][1])
        one = sum(1 << k for k in cnt)
        two = sum(1 << k for k, v in cnt.items() if v >= 2)
        kid = int(not any(x in KID_BLOCK or KID_STEM.match(x) for x in w))
        cands.append((level_of(w, lex, tags), kid, one, two, tags, s, p, w))
    print("candidates", len(cands), collections.Counter(c[0] for c in cands))
    # Balanced choice: per level, prefer sentences whose words and structures are still under-represented.
    rng = random.Random(20261223)
    rng.shuffle(cands)
    want = {1: 2600, 2: 4200, 3: 4600, 4: 2800, 5: 1300}
    used, start, tagc = collections.Counter(), collections.Counter(), collections.Counter()
    pick, got = [], collections.Counter()
    for strict in (3, 8, 25, 10 ** 9):
        rest = []
        for c in cands:
            lv, w = c[0], c[7]
            content = [x for x in w if lex[x][0] < 6.0]
            if got[lv] < want[lv] and all(used[x] < strict * 4 for x in content) and start[" ".join(w[:3])] < strict:
                pick.append(c)
                got[lv] += 1
                used.update(content)
                start[" ".join(w[:3])] += 1
                tagc.update(c[4])
            else:
                rest.append(c)
        cands = rest
    pick.sort(key=lambda c: (c[0], len(c[7]), c[5]))
    lines = [f"{l}\t{k}\t{a:x}\t{b:x}\t{''.join(TAG_CODE[t] for t in g)}\t{s}\t{p}" for l, k, a, b, g, s, p, _ in pick]
    head = "#" + ",".join(f"{TAG_CODE[n]}={n}" for n, _ in TAGS)
    open(out, "wb").write(gzip.compress(("\n".join([head] + lines) + "\n").encode(), 9, mtime=0))
    print(len(pick), "sentences", dict(sorted(got.items())), "kid", sum(c[1] for c in pick), "distinct words", len(used))
    print("tags", dict(tagc))
    per = [sum(1 for c in pick if c[3] >> k & 1) for k in range(SOUNDS)]
    print("sentences with each sound twice:", per)
    for c in rng.sample(pick, 14):
        print(f"  L{c[0]} kid{c[1]} {c[5]}  |  {c[6]}  {c[4]}")


OKCAP = set("I I'm I'll I've I'd Monday Tuesday Wednesday Thursday Friday Saturday Sunday January February March April May June July August "
            "September October November December English Portuguese Spanish French Italian Brazil Brazilian Canada London Paris Europe America American "
            "Australia Christmas Internet".split())

if __name__ == "__main__":
    main()
