"""Builds app/src/main/assets/sentences.bin: natural English sentences with a Portuguese translation.

usage: python build_sentences.py list  <tatoeba dir> <lexicon.bin> <out to_review.tsv.gz>
       python build_sentences.py build <tatoeba dir> <lexicon.bin> <reviewed.tsv.gz> <out sentences.bin>

Nothing reaches a learner, who may be a child, without passing word lists, lists of expressions in
both languages ("to sleep with" has no bad word) and a reading by a language model of every single
sentence (review_sentences.py): is it fine for a child, for an adult, for nobody, and does the
Portuguese say the same? "list" writes what has to be read; "build" uses only what is fine in a class
of ten-year-olds. The kid mark is stricter still: husbands, wine and pain are for grown-ups' lessons.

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
# Fine words, unfit expressions: for nobody ...
NEVER = re.compile(r"\b(sle(ep|pt|eps|eping) (with|together)|in bed with|(make|made|makes|making) love|turn(ed|s|ing)? (me|him|her|you) on|undress\w*|strip(ped|ping|per|pers)?|nipples?|seduc\w*|adulter\w*|one-night|hookers?|"
                   r"brothels?|playboys?|panties|topless|erotic\w*|kinky|harass\w*|molest\w*|incest|pervert\w*|(get|got) laid|hang(ed)? (him|her|my|your)self|beat(s|en|ing)? (his|her|my|your) (wife|kids|children|son|daughter)|"
                   r"last (woman|man) on earth|foreigners|immigrants|refugees|blacks|negro\w*|gyps(y|ies)|savages?|barbarian\w*|lynch\w*|behead\w*|slaughter\w*|overdos\w*|drop dead|shut up|get lost|disgusting|worthless|"
                   r"(all |most |many )?(women|men|girls|boys|wives|husbands|foreigners|americans|the poor|the rich|poor people|rich people) (are|aren't|can't|cannot|can|should|shouldn't|always|never|like|love|hate|talk|want|need|don't|have|do))\b")
NEVER_PT = re.compile(r"\b(dorm\w* com|dorm\w* juntos|transa\w*|f(azer|ez|izemos|azem|aziam) amor|pelad[oa]s?|nu[as]?|nuas|put[ao]s?|merda|fod\w*|caralho|porra|cacete|bundas?|tesão|gostosas?|estupr\w*|estrangeiros|bater em mulher)\b")
# ... or not for a child: grown-up romance, violence, death, drink, insults, crime, politics, faith, sorrow.
KID_NEVER = re.compile(
    r"\b(affairs?|bikini|kiss\w*|butt|cheat\w*|lovers?|dat(e|ed|es|ing) (him|her|me|you|a|my|his)|honeymoon|attractive|hot (girl|guy|woman|man)|girlfriends?|boyfriends?|romantic\w*|romance|passionate\w*|jealous\w*|crush on|in love|ask(ed)? (me|her|him|you) out|"
    r"(go|goes|went|going|gone) out with|propos(ed|ing) to|engaged|marr\w+|weddings?|brides?|groom|divorc\w*|wife|wives|husbands?|had a baby|having a baby|expecting|gave birth|birth control|intimate|single (man|men|woman|women|mother|parent)|take off (your|her|his|my) (clothes|shirt|dress|pants)|"
    r"beat (him|her|me|them|up)|hit (him|her|me|his|them|you)|punch\w*|kick(ed)? (him|her|me|you|out)|chok\w*|drown\w*|kni(fe|ves)|swords?|bullets?|shots|weapons?|wars?|fights?|fought|fighting|feud\w*|enem(y|ies)|attack\w*|threat\w*|kidnap\w*|hostages?|violen\w*|cruel\w*|bull(y|ied|ies|ying)|whip\w*|"
    r"burn(ed|t)? (alive|to)|slap\w*|scream\w*|revenge|destroy\w*|battles?|soldiers?|army|armies|military|troops|bomb\w*|explo(de|des|ded|sion|sions|sive)|die[sd]?|dying|dead\w*|deaths?|kill\w*|graves?|coffins?|pass(ed|es)? away|funerals?|suicid\w*|murder\w*|bur(y|ied)|fatal\w*|mourn\w*|"
    r"last words|poison\w*|cancer|orphan\w*|widow\w*|drunk\w*|intoxicated|wines?|beers?|whisk\w*|vodka|rum|gin|alcohol\w*|cigar\w*|smok(e|es|ed|er|ers|ing)|tobacco|drugs?|addict\w*|hangover|sober|liquor|bars?|pubs?|bartenders?|champagne|cocktails?|drink(s|ing)? (too much|a lot|heavily)|"
    r"stupid\w*|idiot\w*|moron\w*|fool\w*|dumb|ugl\w*|fat|losers?|hate[sd]?|hatred|liars?|lied|lying to|tell(ing|s)? lies|jerk|bastard|cowards?|despise\w*|crazy|insane|madman|nuts|none of your business|shameful\w*|selfish|lazy|"
    r"governments?|presidents?|elections?|vot(e|es|ed|ing|ers?)|communis\w*|fascis\w*|democra\w*|politic\w*|church\w*|mosques?|temples?|pray\w*|gods?|bible|religio\w*|sins?|sinners?|devil\w*|hell|priests?|racial|races?|abort\w*|revolution\w*|dictator\w*|taxes|taxable|"
    r"steal\w*|stole\w*|rob(bed|ber|bers|bery)?|thie(f|ves)|jail\w*|prison\w*|police\w*|cops?|crimes?|criminals?|arrest\w*|guilty|innocent|trial|lawyers?|court|sued?|illegal\w*|smuggl\w*|brib\w*|gambl\w*|bets?|betting|casinos?|blackmail\w*|suspects?|suspected|"
    r"fart\w*|pee[sd]?|poop\w*|vomit\w*|diarrh\w*|puke\w*|(throw|threw) up|blood\w*|bleed\w*|depress\w*|lonel\w*|suffer\w*|miserabl\w*|despair\w*|hopeless|desperate\w*|abandon\w*|abus\w*|pain|pains|painful\w*|ill|sick\w*|surger\w*|wound\w*|injur\w*|heartbroken|"
    r"broke (his|her|my|your) heart|unhappy|naked|nude\w*|breasts?|bra|underwear|pregnan\w*|venereal|condoms?)\b")
KID_NEVER_PT = re.compile(
    r"\b(beij(ar|ou|o|os|aram|ando)|grávid\w*|namor\w*|casad[oa]s?|casar\w*|casou|casamento|noiv\w*|bêbad\w*|embriag\w*|cervejas?|vinhos?|álcool|alco[óo]l\w*|fum(ar|a|o|ou|ando|ante|antes)|cigarr\w*|drogas?|mat(ar|ou|aram|em|ando)|mortos?|mortas?|mortes?|morr(e|er|eu|eram|em|endo|i)|"
    r"assassin\w*|sangu\w*|armas?|tiros?|guerras?|inimig\w*|brig(a|as|ar|ou|aram|ando)|ódio|odei\w*|burr[oa]s?|idiot\w*|estúpid\w*|gord[oa]s?|inferno|diabo|deus|igrejas?|rez(ar|a|o|ou)|polícias?|polici\w*|pris(ão|ões|ioneir\w*)|ladr\w*|roub\w*|divorci\w*|divórci\w*|amantes?|tra(iu|ição|indo)|"
    r"suicid\w*|depress(ão|iv\w*)|louc[oa]s?|maluc[oa]s?|ciúm\w*|paquer\w*|sedu\w*|esposas?|marid\w*|apaixonad\w*|sexo|sexua\w*|ferid[oa]s?|bater|bateu em|apanh(ou|ar) d)\b")
# When it is said in one language it has to be there in the other. A reader easily misses a lost "yesterday".
BACK = [(re.compile(rf"\b({p})\b"), re.compile(rf"\b({e})\b")) for p, e in [
    ("ontem", "yesterday|last night|the other day"), ("amanhã", "tomorrow"), ("hoje", "today|tonight|this (?:morning|afternoon|evening|night)|nowadays|these days|still|now"),
    ("sempre", "always|ever|forever|still|usually|all the time|(?:every|any)time|every time|whenever|wherever|kee?p\\w*|kept|as long as|constantly|regularly|never stops?"),
]]
PAIRS = [(re.compile(rf"\b({e})\b"), re.compile(rf"\b({p})\b")) for e, p in [
    ("yesterday", "ontem"), ("tomorrow", "amanhã"), ("today", "hoje"), ("tonight", "hoje|esta noite|essa noite|à noite|de noite"), ("always", "sempre|vive|toda vez"),
    ("two", "duas|dois|segunda|par|ambos|ambas|2"), ("three", "três|3"), ("four", "quatro|4"), ("five", "cinco|5"), ("six", "seis|meia dúzia|6"), ("seven", "sete|7"), ("eight", "oito|8"), ("nine", "nove|9"), ("ten", "dez|10"), ("twenty", "vinte|20"),
    ("monday", "segunda|segundas"), ("tuesday", "terça|terças"), ("wednesday", "quarta|quartas"), ("thursday", "quinta|quintas"), ("friday", "sexta|sextas"), ("saturday", "sábado|sábados"), ("sunday", "domingo|domingos"),
]]
NOT_EN = re.compile(r"\b(not|no|never|nobody|nothing|nowhere|none|neither|nor|without|cannot|hardly|barely|\w+n't)\b")
NOT_PT = re.compile(r"\b(não|nunca|jamais|ninguém|nada|nenhum|nenhuma|nem|sem|tampouco|mal)\b")
# Words that look alike and mean something else.
FALSE_FRIENDS = [(re.compile(rf"\b({e})\b"), re.compile(rf"\b({p})\b")) for e, p in [
    ("librar(y|ies)", "livrarias?"), ("actually", "atualmente"), ("actual", "atual"), ("pretend\\w*", "pretend\\w*"), ("parents", "parentes"), ("push\\w*", "pux\\w*"), ("assist\\w*", "assist\\w*"), ("attend\\w*", "atend\\w*"),
    ("lunch", "lanche"), ("fabrics?", "fábricas?"), ("eventually", "eventualmente"), ("notices?", "notícias?"), ("novels?", "novelas?"), ("exquisite", "esquisit\\w*"), ("support\\w*", "suport\\w*"), ("realiz\\w*", "realiz\\w*"),
    ("intend\\w*", "entend\\w*"), ("costumes?", "costumes?"), ("legends?", "legendas?"), ("lectures?", "leituras?"), ("mayor", "maior"), ("sensible", "sensíve\\w*"), ("sympath\\w*", "simp\\w*"), ("reports?", "repórter\\w*"), ("college", "colégio"), ("sort of", "sorte"),
    ("resum\\w*", "resum\\w*"), ("comprehensive", "compreensiv\\w*"), ("injur\\w*", "injúri\\w*"), ("large", "larg\\w*"), ("physicians?", "físicos?"), ("pie", "pia"), ("ordinary", "ordinári\\w*"), ("prejudice\\w*", "prejuízo\\w*"), ("enroll\\w*", "enrol\\w*"),
]]


def agree(en, pt):
    """False when the translation certainly loses or changes something. Tags like "isn't it?" are not worth the doubt."""
    if any(e.search(en) and not p.search(pt) for e, p in PAIRS) or any(p.search(pt) and not e.search(en) for p, e in BACK):
        return False
    return bool(NOT_EN.search(en)) == bool(NOT_PT.search(pt)) and not any(e.search(en) and p.search(pt) for e, p in FALSE_FRIENDS)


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


def reviewed(path):
    """english sentence -> verdict of review_sentences.py"""
    return {c[0]: (c[1], c[2]) for c in (l.split("\t") for l in gzip.open(path, "rt", encoding="utf8").read().splitlines())}


def main():
    mode, root, lexpath = sys.argv[1:4]
    verdict = reviewed(sys.argv[4]) if mode == "build" else None
    out = sys.argv[-1]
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
        if any(BLOCK_STEM.match(x) for x in w) or NEVER.search(s.lower()):
            continue
        if verdict is not None and verdict.get(s) != ("child", "right"):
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
        if NEVER_PT.search(p.lower()) or not agree(s.lower(), p.lower()):
            continue
        tags = [n for n, r in TAGS if r.search(s.lower())]
        cnt = collections.Counter(x for y in w for x in lex[y][1])
        one = sum(1 << k for k in cnt)
        two = sum(1 << k for k, v in cnt.items() if v >= 2)
        kid = int(not any(x in KID_BLOCK or KID_STEM.match(x) for x in w) and not KID_NEVER.search(s.lower()) and not KID_NEVER_PT.search(p.lower()))
        cands.append((level_of(w, lex, tags), kid, one, two, tags, s, p, w))
    print("candidates", len(cands), collections.Counter(c[0] for c in cands))
    # Balanced choice: per level, prefer sentences whose words and structures are still under-represented.
    rng = random.Random(20261223)
    rng.shuffle(cands)
    want = {1: 2600, 2: 4200, 3: 4600, 4: 2800, 5: 1300}
    if mode == "list":
        want = {k: int(v * 1.4) for k, v in want.items()}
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
    if mode == "list":
        open(out, "wb").write(gzip.compress("".join(f"{c[5]}\t{c[6]}\n" for c in pick).encode(), 9, mtime=0))
        return print(len(pick), "sentences to read,", sum(c[1] for c in pick), "of them maybe for children")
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
