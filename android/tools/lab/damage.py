"""Good sentences of natives, damaged by rule the way Brazilians miss them: what a small network needs to learn to repair.

    python damage.py <out folder> [--text folder] [--not file ...] [--n 60000] [--calm 70000] [--every 1] [--show 0] [--seed 1]

--text   folder with the two files of Tatoeba; what is missing there is downloaded (36 MB)
--not    files whose sentences may not be used on either side: assets/sentences.bin, tools/lab/data/grammar_pairs.tsv,
         tools/lab/data/grammar_talk.tsv and the exam.tsv and choose.tsv of jle.py. Give all of them, or the exams tell nothing.
--every  use only every so many sentences (for a quick look); --show 5 prints five examples of every rule

Needs only the standard library. Writes

  made.tsv   said TAB right TAB skills TAB rules: the damaged sentences, one in four with two or three mistakes
  calm.tsv   other good ones, to be given back as they are

Shares: articles 25%, prepositions 20%, what follows a verb 13%, plurals 12%, past tense 10%, all other grammar skills 20%.

Nouns, adjectives and names are learned from the sentences themselves. A damage has to be wrong, so each rule only fires where
its words leave no way out, and where that is not certain, what it makes is looked up: when all its new groups of three words
are common among natives ("go to school" from "go to the school"), it is thrown away.

Sentences: Tatoeba, https://tatoeba.org, CC BY 2.0 FR, only those by people who call themselves native speakers of English. The
export changes every Saturday, so another day gives other sentences. Keep the files out of the repository.
"""
from __future__ import annotations

import argparse
import bz2
import collections
import gzip
import os
import random
import re
import sys
import tarfile
import time
import urllib.request

FILES = {"user_languages.tar.bz2": "https://downloads.tatoeba.org/exports/user_languages.tar.bz2",
         "eng_sentences_detailed.tsv.bz2": "https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences_detailed.tsv.bz2"}
SHARE = {"article": .25, "preposition": .20, "verb": .13, "plural": .12, "past": .10, "other": .20}
R = random.Random(1)

# ---------------------------------------------------------------- verbs

IRREGULAR = [v.split() for v in """become became become;begin began begun;break broke broken;bring brought brought;build built built;buy bought bought;catch caught caught;
choose chose chosen;come came come;cost cost cost;cut cut cut;do did done;draw drew drawn;drink drank drunk;drive drove driven;eat ate eaten;fall fell fallen;feed fed fed;
feel felt felt;fight fought fought;find found found;fly flew flown;forget forgot forgotten;get got gotten;give gave given;go went gone;grow grew grown;have had had;hear heard heard;
hide hid hidden;hit hit hit;hold held held;hurt hurt hurt;keep kept kept;know knew known;lead led led;leave left left;lend lent lent;let let let;lose lost lost;make made made;
mean meant meant;meet met met;pay paid paid;put put put;read read read;ride rode ridden;run ran run;say said said;see saw seen;sell sold sold;send sent sent;set set set;shut shut shut;
sing sang sung;sit sat sat;sleep slept slept;speak spoke spoken;spend spent spent;stand stood stood;steal stole stolen;swim swam swum;take took taken;teach taught taught;tell told told;
think thought thought;throw threw thrown;understand understood understood;wake woke woken;wear wore worn;win won won;write wrote written""".replace("\n", "").split(";")]
REGULAR = """work live like play study want need help love look start stop talk walk watch open close call try use ask answer cook clean travel visit wait listen stay move change enjoy finish
happen believe agree plan decide hope miss arrive depend belong seem laugh smile dance rain snow learn turn follow create remember explain prefer suggest worry carry marry hurry copy cry add
allow appear argue arrange avoid bake borrow brush burn celebrate chat check climb collect complain count cross deliver destroy die discuss dislike divide drop earn end escape examine expect
fail fill fix guess hate hug imagine improve invite join joke jump kill kiss knock land last lie lift lock manage mention mix notice offer order own pack paint park pass phone pick
plant practice prepare press print promise protect push rent repair repeat reply rest return save search serve share shop shout sign smoke solve sound spill surprise taste thank touch
train translate trust type warn wash waste whisper wish wonder yell""".split()
DOUBLED = set("get run swim sit put cut stop win shop plan chat drop begin forget let hit shut set hug".split())
STATES = "know want like need understand believe hate remember prefer".split()


def third(v):
    return {"have": "has", "be": "is"}.get(v) or (v + "es" if re.search("(s|sh|ch|x|z|o)$", v) else v[:-1] + "ies" if re.search("[^aeiou]y$", v) else v + "s")


def ing(v):
    return v[:-2] + "ying" if v.endswith("ie") else v + v[-1] + "ing" if v in DOUBLED else v[:-1] + "ing" if re.search("[^eoy]e$", v) else v + "ing"


def ed(v):
    return v + "d" if v.endswith("e") else v[:-1] + "ied" if re.search("[^aeiou]y$", v) else v + v[-1] + "ed" if v in DOUBLED else v + "ed"


PASTS = {**{v: ed(v) for v in REGULAR}, **{b: p for b, p, _ in IRREGULAR}}
PARTS = {**{v: ed(v) for v in REGULAR}, **{b: q for b, _, q in IRREGULAR}}
VERBS = set(PASTS)
THIRD, ING = {third(v): v for v in VERBS}, {ing(v): v for v in VERBS}
PAST = {p: v for v, p in PASTS.items() if p != v and p not in VERBS}
PART = {q: v for v, q in PARTS.items()}

# ---------------------------------------------------------------- nouns and names

MANY = dict(man="men", woman="women", child="children", foot="feet", tooth="teeth", person="people", knife="knives", wife="wives", life="lives", leaf="leaves", shelf="shelves", mouse="mice")


def plural(n):
    return MANY.get(n) or (n + "es" if re.search("(s|sh|ch|x|z)$", n) else n[:-1] + "ies" if re.search("[^aeiou]y$", n) else n + "s")


# Names that fill the archive, a few of them in every third sentence, and the ones that take their place.
HIS = set("""Tom John Ziri Yanni Sami Mennad Walid Jackson Fadil Gabriel Jonas Claudio Paul Matthew Felix Adriano Carlos Dan Boris Bill Bob Jack Ken Jim Mike Peter Antonio Karim Ali James
David Mark George Nick Tony Ted Fred Santiago Edmundo Igor Flavio Rodrigo Ivan Michael Robert Stefan Miroslav Oleg Leon Diego Vladimir Benedito Martino Lorenzo Silas Damiano Bruno William
Isaac Elias Kevin Brian Eric Simon Adam Daniel""".split())
HERS = set("""Mary Rima Skura Layla Baya Isabella Martha Linda Alice Sandra Melissa Amanda Anna Jessica Amelia Nuja Olivia Maria Mira Dania Jane Kate Lucy Emily Nancy Ann Betty Sally Susan
Lisa Barbara Sarah Laura Julia Helen Carol Emma Nina Katia Lidia Meg Cindy""".split())
MEN = "Tom Peter Mark Daniel Paul Brian Kevin Eric Simon Adam Bruno Lucas Pedro".split()
WOMEN = "Anna Julia Laura Emma Lucy Helen Sarah Alice Carol Nina Mary Clara Paula".split()
OURS = set(MEN + WOMEN)
DAY, MONTH = "Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday", "January|February|March|April|May|June|July|August|September|October|November|December"
TONGUE = "English|French|Spanish|German|Portuguese|Japanese|Chinese|Italian|Russian|Arabic"
LAND = "Brazil|Canada|Japan|France|Germany|Italy|Spain|England|China|Australia|Mexico|Russia|India|Portugal|Europe|Africa|Asia|America|London|Paris|Boston|Chicago|Tokyo|Berlin|Rome"
CAPITAL = OURS | set("I TV OK CD DVD USA UK Mr Mrs Ms Dr Christmas Easter God Earth Internet Halloween United States New York American British Canadian Australian European".split()) | {
    w for x in (DAY, MONTH, TONGUE, LAND) for w in x.split("|")} | {d + "s" for d in DAY.split("|")}

# ---------------------------------------------------------------- what the sentences teach about words

ENDS = set(""". , ? ! in on at for of to with and is was are were that from or but when because if will has had by than who which where about after before since until into near i he she
it we they you do does did can could would should must yesterday today tomorrow here there now again so then while as during over under every last next this""".split())
TOKEN = re.compile(r"[a-z]+(?:'[a-z]+)*|[.,?!]")
NOUN, LOOSE, ADJ, STRANGE = set(), set(), set(), set()  # nouns; those that also stand alone (coffee, school); adjectives; words that are names
ONE: dict[str, str] = {}  # plural to singular


def learn(sentences):
    """Nouns are what stands at the end of a phrase after an article, adjectives what "very" goes with."""
    word, very = collections.Counter(), collections.Counter()
    one, held, bare = collections.Counter(), collections.Counter(), collections.Counter()
    where = {**dict.fromkeys("a an one every each another".split(), one), **dict.fromkeys("the my your his her our their this that".split(), held),
             **dict.fromkeys("^ to at in of for with from like likes have had has need want is was and or drink eat about without love on into no through during some much any".split(), bare)}
    for s in sentences:
        t = ["^"] + TOKEN.findall(s.lower()) + ["."]
        word.update(t)
        for x, y, z in zip(t, t[1:], t[2:]):
            if z in ENDS and x in where:
                where[x][y] += 1
            if x == "very":
                very[y] += 1
    no = set("""other lot bit few little matter wish favorite second hundred thousand million couple end one in on like can will up thought need say well leave saw look try kind coming open mind
start turn close fast half set suspect least most more same good right part rest five third first last can't the and she you him her them who that this have way way""".split())
    NOUN.update(n for n in one if one[n] >= 3 and one[n] + held[n] >= 6 and word[plural(n)] >= 2 and n not in no and len(n) > 2)
    LOOSE.update(n for n in NOUN if bare[n] > .06 * (one[n] + held[n] + bare[n]))
    ONE.update({plural(n): n for n in NOUN if plural(n) not in ("clothes", "glasses", "goods", "news")})
    ONE.update({p: s for s, p in MANY.items()})
    adverbs = set("much many few little often soon well far late early quickly slowly badly easily carefully seriously loudly fast hard long".split())
    ADJ.update(w for w in very if very[w] >= 3 and w not in adverbs)


def head(ws):
    """Which of the words after an article is the noun it belongs to, or None."""
    k = 0
    while k + 1 < len(ws) and (ws[k] in ADJ or ws[k] in ("very", "really", "good", "right", "new", "old")) and (ws[k + 1] in NOUN or ws[k + 1] in ADJ):
        k += 1
    if ws[k] not in NOUN:
        return None
    while k + 1 < len(ws) and ws[k + 1] in NOUN and ws[k + 1] not in VERBS:
        k += 1
    return k


# ---------------------------------------------------------------- tools for the rules

PEOPLE = "|".join(MEN + WOMEN)
ONES = f"he|she|{PEOPLE}|everybody|everyone|nobody|somebody|someone"
HE = "it|" + ONES
OWN = "my|your|his|her|our|their"
WHO = f"i|you|we|they|{HE}|(?:{OWN}|the) [a-z]+"
ME = {"me": "I", "you": "you", "him": "he", "her": "she", "us": "we", "them": "they"}
NUM = "two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|forty|fifty"
SPAN = "years|months|weeks|days|hours|minutes"
STOP = r"(?= ?[.,?!]| (?:and|is|was|for|in|with|last|next|when|because|by|on|this|every|to|at|but|or|if|so|tomorrow|yesterday|today|now|again|here|there|then|before|after)\b)"
AM = {"i": ("am", "have"), "he": ("is", "has"), "you": ("are", "have")}
RULES = []


def rule(group, skill, weight, pattern, to, sure=False):
    """to: the new text, several to choose from, or a function of the match. sure: wrong wherever it fires, so it is not looked up."""
    RULES.append((group, "grm." + skill, weight, re.compile(r"(?<![\w'])(?:" + pattern + r")(?![\w'])", re.I), to, sure))


def table(group, skill, weight, text, sure=False):
    """One rule per line: pattern > new text | another one."""
    lines = [x for x in text.strip().split("\n") if x.strip()]
    for x in lines:
        p, to = x.split(" > ")
        rule(group, skill, weight / len(lines), p.strip(), [t.strip() for t in to.split(" | ")], sure)


def filled(to, m):
    """The new text. {make} takes the form that the first word of the match had."""
    if callable(to):
        return to(m)
    t = m.expand(R.choice(to) if isinstance(to, list) else to)
    v = re.search(r"\{([a-z]+)\}", t)
    if v:
        w, b = m.group(1).lower(), v.group(1)
        t = t.replace(v.group(), PASTS[b] if w in PAST else ing(b) if w in ING else third(b) if w in THIRD else PARTS[b] if w in PART and w not in VERBS else b)
    return t


def before(m):
    w = m.string[:m.start()].split()
    return w[-1].lower() if w else ""


def after(m):
    x = re.match(r"\s*([A-Za-z']+|[.,?!])", m.string[m.end():])
    return x.group(1).lower() if x else "."


def person(who):
    """i, he or you: which form of the verb goes with it. None when that cannot be told."""
    w = who.lower().split()
    if len(w) == 1:
        return "i" if w[0] == "i" else "you" if w[0] in ("you", "we", "they") else "he"
    return "he" if w[1] in NOUN else "you" if w[1] in ONE else None


def whole(m):
    """The same for the subject of a match, which may be the second of two people."""
    return "you" if before(m) in ("and", "or", "nor") else person(m.group(1))


def form(who, v):
    return third(v) if person(who) == "he" else v


def pick(*options):
    return R.choice(options)


# ---------------------------------------------------------------- articles


def phrase(m, group, never):
    """The words after an article when it cannot be left out: they end in a noun that cannot stand alone."""
    ws = m.group(group).split()
    k = head([w.lower() for w in ws])
    if k is None or ws[k].lower() in LOOSE or ws[k].lower() in never:
        return None
    return " ".join(ws) if (ws[k + 1].lower() if k + 1 < len(ws) else after(m)) in ENDS else None


def no_a(m):
    return None if before(m) in ("such", "what", "quite", "many", "half", "once", "twice", "times", "not", "of", "just") else phrase(m, 1, ("year", "day", "week", "hour", "month", "minute"))


def no_the(m):
    return None if before(m) in ("by", "all", "both", "half") else phrase(m, 1, ("president", "king", "queen", "college", "sea", "morning", "evening", "afternoon"))


def the_my(m):
    n = m.group().split()[1].lower()
    return "the " + m.group() if before(m) not in ("the", "all", "both", "of") and (n in NOUN or n in ONE) else None


rule("article", "article", 44, r"an? ((?:[a-z]+ ){0,3}[a-z]+)", no_a)
rule("article", "article", 16, r"the ((?:[a-z]+ ){0,2}[a-z]+)", no_the)
rule("article", "article", 6, r"the ((?:same|first|second|third|last|only|best|worst|right|wrong|(?!forest|interest|request|honest|protest|contest|harvest|modest)[a-z]{3,}est|most [a-z]+) [a-z]+)", lambda m: m.group(1) if before(m) not in ("it's", "all") else None)
rule("article", "article", 3, r"in the (morning|afternoon|evening)", r"in \1")
rule("article", "article", 6, rf"(in|to|from|of|about|visit|visited|like|love|leave|left) ({LAND}){STOP}", r"\1 the \2", True)
rule("article", "article", 4, rf"(speak|speaks|speaking|spoke|learn|learning|learned|study|studying|studied|teach|teaches|understand|in) ({TONGUE}|math|history)"
                              r"(?= ?[.,?!]| (?:very|well|at|and|every|for|in|so|when|because)\b)", r"\1 the \2", True)
rule("article", "article", 4, rf"(?:{OWN}) [a-z]+", the_my, True)
rule("article", "article", 4, rf"(have|had|has|eat|eats|ate|before|after|for|having|eating|skip|skipped) (breakfast|lunch|dinner){STOP}", r"\1 the \2")
rule("article", "article", 3, rf"(go|goes|went|get|gets|got|came|drive|walk)( back)? to (work|bed){STOP}", r"\1\2 to the \3", True)
rule("article", "article", 2, rf"(?<!hard )at (work|home){STOP}", r"at the \1", True)
rule("article", "article", 2, r"most ([a-z]+)", lambda m: pick(f"the most {m.group(1)}", f"most of {m.group(1)}", f"the most of {m.group(1)}") if m.group(1).lower() in ONE and before(m) != "the" else None)
rule("article", "article", 6, r"an ([a-z]+)", r"a \1", True)
rule("article", "article", 2, r"a ([bcdfgjklmnpqrstvwxyz][a-z]+)", r"an \1", True)

# ---------------------------------------------------------------- prepositions

table("preposition", "prep", 42, r"""
(depend|depends|depended) on > \1 of | \1 of | \1 from
(good|bad|great|terrible) at(?! all) > \1 in | \1 on
interested in > interested on | interested for | interested about
married to > married with
(listen|listens|listened|listening) to > \1
(look|looks|looked|looking) at > \1 to | \1
(wait|waits|waited|waiting) for > \1 | \1 | \1 by
(arrive|arrives|arrived|arriving) (?:at|in) > \1 to | \1 on
(think|thinks|thought|thinking) (?:about|of) > \1 in
(dream|dreams|dreamed|dreaming) (?:about|of) > \1 with
(afraid|scared) of > \1 from | \1 with
proud of > proud with | proud from
full of > full with
famous for > famous by
responsible for > responsible by | responsible of
different from > different of
similar to > similar with | similar of
(worried|worry|worries) about > \1 with
(laugh|laughed|laughing|laughs) at(?! (?:least|all|first|last|once)) > \1 of
(pay|paid|pays|paying) for > \1 | \1 by
(ask|asked|asks|asking) for > \1
(belong|belongs|belonged) to > \1 of
(participate|participated|participates|participating) in > \1 of | \1 on
(spend|spent|spends|spending) ((?:[a-z]+ ){0,3}?(?:money|dollars|fortune|much|more|lot|it) )on > \1 \2with | \1 \2in
in love with > in love for | in love by
(smile|smiled|smiling) at > \1 to | \1 for
(remind|reminds|reminded) (me|him|her|us|them) of > \1 \2
(borrow|borrowed|borrowing) ((?:[a-z]+ ){1,3}?)from > \1 \2of
(thanks|thank you) for > \1 by | \1 of
according to > according with
(apologize|apologized|apologizing) for > \1 by
covered with > covered of
in front of > in front
(next|close) to(?= (?:the|a|my|your|his|her|our|their|me|you|him|us|them|it|each)\b) > \1 of | \1
far from > far of
(agree|agreed|agrees|disagree) with > \1 of | \1
""")
table("preposition", "prep_time", 28, rf"""
on ((?:{DAY})s?) > in \1 | at \1
on my birthday > in my birthday
in ({MONTH}) > on \1 | at \1
at (one|two|three|four|five|six|seven|eight|nine|ten|eleven|noon|midnight)(?= ?[.,?!]| (?:o'clock|thirty|fifteen|in|on|tomorrow|tonight|sharp|and)\b) > in \1 | on \1
in the (morning|afternoon|evening){STOP} > at the \1 | on the \1
at the (party|concert|bus stop|traffic light) > in the \1 | on the \1
on the (floor|ground|roof|shelf|beach) > in the \1 | at the \1
on the (table|wall|sofa|couch|desk|plate) > in the \1
on (the phone|TV|television|the internet|the radio) > in \1 | at \1
at night > in night | at the night | at the night
at home > in home | in home | on home
by (car|bus|train|plane|bike|taxi|boat) > of \1 | with \1 | in \1
on foot > by foot | of foot
on (vacation|holiday) > in \1 | of \1
on purpose > of purpose | by purpose
""")


def in_last(m):
    if before(m) in "the in of since till until by from for my this at during before after about it's was is than".split():
        return None
    return pick(f"in {m.group()}", f"in the {m.group()}", f"on {m.group()}")


def to_place(m):
    go, place = m.groups()
    if place.split()[-1].lower() in VERBS - NOUN:
        return None
    return pick(f"{go} {place}", f"{go} {place}", f"{go} {place}", f"{go} in {place}", f"{go} at {place}")


rule("preposition", "prep_time", 4, rf"(?:next|last) (?:week|month|year|summer|winter|{DAY}){STOP}", in_last, True)
rule("preposition", "prep", 16, r"(go|goes|went|going|gone|come|came|coming|travel|traveled|drive|drove|walk|walked|return|returned|back|get|got) to "
                                rf"((?:the|a|{OWN}|{LAND}|school|work|church|bed)(?: [a-z]+)?)", to_place)
rule("preposition", "prep", 5, r"(go|goes|went|going|get|got|come|came|coming|arrive|arrived|walk|walked|drove) home", [r"\1 to home", r"\1 to home", r"\1 to the home", r"\1 in home"], True)
rule("preposition", "prep", 3, r"(go|goes|went|going|come|came|coming) (there|here|abroad|upstairs|downstairs)", r"\1 to \2", True)
rule("preposition", "prep", 3, r"(go|goes|went|going|gone) (shopping|swimming|fishing|camping|skiing|jogging|hiking|dancing)", r"\1 to \2", True)
table("preposition", "prep", 14, rf"""
(enter|entered|enters|entering) (the|a|my|your|his|her|this) > \1 in \2 | \1 at \2 | \1 on \2
(discuss|discussed|discussing) > \1 about
(marry|married|marrying) (me|him|her|you|{PEOPLE}|a) > \1 with \2
(call|called|calling|phoned) (me|him|her|us|them|you|{PEOPLE}) > \1 to \2
(tell|told|tells) (me|him|her|us|them|you|{PEOPLE}) > \1 to \2 | \1 for \2
(ask|asked|asks) (me|him|her|us|them|you|{PEOPLE}) > \1 to \2
(answer|answered) (me|him|her|the|my|that|this|your) > \1 to \2
((?:i|you|we|they|he|she|don't|didn't|doesn't|really) (?:need|needs|needed|like|likes)) (a|some|my|your|more|money|help|you|it|this|that) > \1 of \2
(remember|forgot|forget) (the|my|your|his|her|it|me|that|this) > \1 of \2
""")

# ---------------------------------------------------------------- what follows a verb


def bare_to(m):
    v = m.group(2).lower()
    return f"{m.group(1)} {v}" if v in VERBS or v == "be" else None


def to_ing(m):
    v = ING.get(m.group(2).lower())
    return v and pick(f"{m.group(1)} to {v}", f"{m.group(1)} to {v}", f"{m.group(1)} {v}")


def only_verb(m):
    v = ING.get(m.group(2).lower())
    return f"{m.group(1)} {v}" if v and v not in NOUN and v != "work" else None


def after_prep(m):
    w = m.group(2).lower()
    if w not in ING or w in NOUN or w in ("building", "meeting", "feeling", "painting", "shopping") or after(m) == "of":
        return None
    return pick(f"{m.group(1)} {ING[w]}", f"{m.group(1)} {ING[w]}", f"{m.group(1)} to {ING[w]}")


def modal(m):
    can, v = m.group(1), m.group(2).lower()
    if v not in VERBS and v != "be" or before(m) in ("a", "the", "of"):
        return None
    if v != "be" and re.search(rf"(?:^|[ ,])(?:he|she|it|{PEOPLE})$", m.string[:m.start()].rstrip(), re.I) and R.random() < .4:
        return f"{can} {third(v)}"
    return pick(f"{can} to {v}", f"{can} to {v}", f"{can} to {v}", f"{can} {ing(v)}")


CANNOT = {"can't": ("no can", "don't can"), "cannot": ("no can", "don't can"), "couldn't": ("no could", "didn't can")}


def didnt_can(m):
    who, can, v = m.groups()
    if person(who) is None or v.lower() not in VERBS:
        return None
    return f"{who} {pick(*CANNOT[can.lower()])} {v}"


def made_me_to(m):
    v = m.group(3).lower()
    return f"{m.group(1)} {m.group(2)} to {v}" if v in VERBS and v not in ("like", "love", "help", "own") else None


def want_that(m):
    who, v = ME[m.group(2).lower()], m.group(3).lower()
    return f"{m.group(1)} that {who} {pick(v, form(who, v))}" if v in VERBS else None


def for_verb(m):
    v = m.group(2).lower()
    return pick(f"{m.group(1)} for {v}", f"{m.group(1)} for {v}", f"{m.group(1)} for to {v}") if v in VERBS else None


rule("verb", "verb_to", 26, r"(want|wants|wanted|need|needs|needed|decided|hope|hopes|hoped|plan|plans|planned|learn|learned|try|tries|tried|trying|forgot|forget|promised|refused|agreed|offered|"
                            r"expect|like|likes|used|able|seems|seemed|began|started|afraid|ready|hard|easy|difficult|important|impossible|nice|glad|happy|time|how|where|what|when) to ([a-z]+)", bare_to)
rule("verb", "modal", 6, r"((?:i|you|we|they|he|she|it) (?:have|has|had)|ought) to ([a-z]+)", bare_to)
rule("verb", "verb_to", 5, r"(want|wants|wanted|decided|hope|hopes|promised|refused|agreed|offered|expect) to ([a-z]+)", lambda m: f"{m.group(1)} {ing(m.group(2).lower())}" if m.group(2).lower() in VERBS else None)
rule("verb", "verb_to", 12, r"(enjoy|enjoys|enjoyed|finish|finished|avoid|avoided|mind|suggest|suggested|keep|keeps|kept|practice|practiced|gave up|give up|can't help|imagine|considered|feel like) ([a-z]+ing)", to_ing)
rule("verb", "verb_to", 3, r"(forward to|used to|stop|stopped) ([a-z]+ing)", only_verb)
rule("verb", "verb_to", 14, r"(for|of|at|about|without|before|after|by|in|from|on|instead of) ([a-z]+ing)", after_prep)
rule("verb", "modal", 18, r"(can|can't|cannot|could|couldn't|must|mustn't|should|shouldn't|may|might|had better) ([a-z]+)", modal, True)
rule("verb", "modal", 2, "(will )?be able to", lambda m: "will can" if m.group(1) else "can" if before(m) == "to" else None, True)
rule("verb", "modal", 2, rf"({WHO}) (can't|cannot|couldn't) ([a-z]+)", didnt_can, True)
rule("verb", "want_you", 6, r"(let|lets|make|makes|made|making) (me|you|him|her|us|them) ([a-z]+)", made_me_to, True)
rule("verb", "verb_to", 3, r"let's ([a-z]+)", lambda m: pick(f"let's to {m.group(1)}", f"let's {ing(m.group(1).lower())}") if m.group(1).lower() in VERBS else None, True)
rule("verb", "want_you", 6, r"(want|wants|wanted|need|needs|needed|would like|expect|expects) (me|you|him|her|us|them) to ([a-z]+)", want_that, True)
rule("verb", "verb_to", 8, r"(here|home|out|there|back|money|store|hospital|library|bank|doctor|minutes|hours) to ([a-z]+)", for_verb)

# ---------------------------------------------------------------- plurals


def one_of(m):
    ws = m.group(2).split()
    for k, w in enumerate(ws):
        s = ONE.get(w.lower())
        if s:
            return f"{m.group(1)} {' '.join(ws[:k] + [s] + ws[k + 1:])}"
        if w.lower() not in ADJ and w.lower() not in ("good", "new", "old", "more", "other"):
            return None
    return None


def every(m):
    ws = m.group(2).split()
    k = head([w.lower() for w in ws])
    if k is None or (ws[k + 1].lower() if k + 1 < len(ws) else after(m)) not in ENDS or m.group(1).lower() in ("this", "that") and ws[k].lower() in LOOSE:
        return None
    return f"{m.group(1)} {' '.join(ws[:k] + [plural(ws[k].lower())] + ws[k + 1:])}"


rule("plural", "plural", 52, rf"({NUM}|hundred|many|several|few|both|these|those|a lot of|lots of|so many|how many|too many) ((?:[a-z]+ ){{0,2}}[a-z]+)", one_of)
table("plural", "plural", 12, """
children > childs | childrens | childrens
men > mans | mens
women > womans | womens
feet > foots | feets
teeth > tooths | teeths
people > peoples
""", True)
rule("plural", "countable", 14, rf"(information|advice|homework|furniture|luggage|baggage|equipment|knowledge|software|evidence|garbage|music){STOP}", r"\1s", True)
rule("plural", "countable", 6, "(some|much) (information|advice|news|furniture|luggage|homework|equipment)",
     lambda m: ("many " if m.group(1).lower() == "much" else "an " if m.group(2)[0].lower() in "aei" else "a ") + m.group(2), True)
rule("plural", "plural", 8, r"(every|each|another|this|that) ((?:[a-z]+ ){0,2}[a-z]+)", every)
rule("plural", "plural", 6, rf"({OWN}) ([a-z]+) (are|were|have|don't)", lambda m: f"{m.group(1)} {ONE[m.group(2).lower()]} {m.group(3)}" if m.group(2).lower() in ONE else None, True)
rule("plural", "plural", 2, r"(different|other|important|difficult|interesting|beautiful|expensive) ([a-z]+)", lambda m: f"{m.group(1)}s {m.group(2)}" if m.group(2).lower() in ONE else None, True)

# ---------------------------------------------------------------- the past

THEN = re.compile(rf"\b(?:yesterday|last (?:night|week|month|year|summer|winter|{DAY})|ago|when (?:i|he|she|we|you|they) (?:was|were)|(?:i|he|she|we|they) (?:was|were) (?:a child|young|little))\b", re.I)
WRONG = dict(x.split(":") for x in """went:goed bought:buyed caught:catched taught:teached thought:thinked brought:bringed ate:eated came:comed took:taked made:maked spoke:speaked wrote:writed
knew:knowed told:telled felt:feeled left:leaved kept:keeped slept:sleeped sold:selled ran:runned drove:drived gave:gived found:finded broke:breaked grew:growed drank:drinked fell:falled paid:payed
said:sayed understood:understanded won:winned wore:weared lost:losed met:meeted sent:sended spent:spended built:builded cut:cutted put:putted hurt:hurted""".split())


def now(m):
    """The verb of a sentence that says it was then."""
    who, v = m.group(1), m.group(2).lower()
    p = whole(m)
    if p is None or not THEN.search(m.string) or v == "had" and (after(m) in PART or after(m) in ("been", "never", "already", "just")):
        return None
    if v in ("was", "were"):
        return f"{who} {AM[p][0]}"
    if v == "didn't":
        return f"{who} doesn't" if p == "he" and R.random() < .5 else f"{who} don't"
    return PAST.get(v) and f"{who} {pick(PAST[v], third(PAST[v]) if p == 'he' else PAST[v])}"


def goed(m):
    who, v = m.group(1), m.group(2).lower()
    return None if v in ("cut", "put", "hurt") and person(who) != "he" else f"{who} {WRONG[v]}"


rule("past", "past", 86, rf"({WHO}|who) ([a-z]+(?:'t)?)", now, True)
rule("past", "past", 14, rf"({WHO}) ({'|'.join(WRONG)})", goed, True)

# ---------------------------------------------------------------- everything else

CALM = ("", "and", "but", "because", "so", "that", "think", "now")  # what may come before a plain statement


def he_go(m):
    who, v = m.group(1), m.group(2).lower()
    if person(who) != "he" or before(m) in ("and", "or", "than"):
        return None
    if v in ("has", "doesn't"):
        return f"{who} have" if v == "has" else f"{who} don't"
    return f"{who} {THIRD[v]}" if v in THIRD and (" " not in who or v not in ONE) else None


def they_is(m):
    return f"{m.group(1)} " + {"are": "is", "were": "was", "aren't": "isn't", "weren't": "wasn't", "have": "has"}[m.group(2).lower()]


def ask(m):
    """Leaves out do, does or did, and puts the verb as in a statement."""
    wh, aux, who, v = m.group(1) or "", m.group(2).lower(), m.group(3), m.group(4).lower()
    if v not in VERBS or person(who) is None or aux == "did" and PASTS[v] == v:
        return None
    return f"{wh}{who} {PASTS[v] if aux == 'did' else pick(v, form(who, v)) if aux == 'does' else v}"


def did_went(m):
    aux, who, v = m.group(1), m.group(2), m.group(3).lower()
    return f"{aux} {who} {PASTS[v] if aux.lower() == 'did' else third(v)}" if v in VERBS and PASTS[v] != v and person(who) else None


def be_after(m):
    wh, be, who = m.group(1), m.group(2).lower(), m.group(3)
    return f"{wh} {who} {'is' if be.startswith(chr(39)) else be}" if person(who) and after(m) != "and" and (" " not in who or after(m) not in NOUN) else None


def no_have(m):
    who, aux, v = m.group(1), m.group(2).lower(), m.group(3).lower()
    if v not in VERBS or aux.startswith("did") and PASTS[v] == v:
        return None
    return f"{who} {pick('no', 'not')} {PASTS[v] if aux.startswith('did') else v}"


def nt_went(m):
    aux, v = m.group(1), m.group(2).lower()
    return f"{aux} {PASTS[v] if aux.lower().startswith('did') else third(v)}" if v in VERBS and PASTS[v] != v else None


def have_there(m):
    if after(m) not in "a an some many no two three four five six several something nothing somebody someone nobody enough too so only always one lots".split() or before(m) not in CALM + ("if", "says", "said", "yesterday,"):
        return None
    return pick("have", "have", "has", "there have", "there has") if m.group(1).strip().lower() in ("is", "'s", "are") else "had"


def years(m):
    who, be = m.group(1), m.group(2).strip().lower()
    return whole(m) and f"{who} {'had' if be in ('was', 'were') else AM[whole(m)][1]} {m.group(3)} years{pick(' old', '')}"


def hungry(m):
    who, be, how, what = m.group(1), m.group(2).strip().lower(), m.group(3) or "", m.group(4)
    if whole(m) is None:
        return None
    has = f"{who} {'had' if be in ('was', 'were') else AM[whole(m)][1]} {how}{what}"
    return has if how or what.lower() in ("right", "scared", "lucky") else pick(has, has, f"{who}{m.group(2)} with {what}")


LONG = re.compile(rf"\b(?:since|for (?:a|an|{NUM}|many|several|the last|more than|over|almost|nearly|about|so)(?: [a-z]+)? ?(?:{SPAN}|year|month|week|time|long))\b", re.I)


def since_now(m):
    """I have lived here for years: I live, or I am living here for years."""
    who, been, v = m.group(1), m.group(2), m.group(3).lower()
    p = whole(m)
    if p is None or not LONG.search(m.string[m.end():]) or before(m) in ("if", "wish") or been and who.lower() == "it":
        return None
    if been and v in ING:
        return pick(f"{who} {AM[p][0]} {v}", f"{who} {AM[p][0]} {v}", f"{who} {third(ING[v]) if p == 'he' else ING[v]}")
    if been:
        return f"{who} {AM[p][0]} {m.group(3)}" if v != "to" else None
    b = PART.get(v)
    return b and pick(*[f"{who} {third(b) if p == 'he' else b}"] * 2, f"{who} {AM[p][0]} {ing(b)}")


def have_went(m):
    v = m.group(m.lastindex).lower()
    b = PART.get(v)
    return m.group()[:-len(v)] + pick(PASTS[b], PASTS[b], b) if b and PASTS[b] != v else None


QUALITIES = set("""red blue green black white yellow big small old new beautiful expensive cheap interesting difficult easy important different nice young tall long short heavy strong dangerous
comfortable delicious famous rich poor clean dirty warm cold hot intelligent""".split())


def turned(m):
    a, q, n = m.group(1), m.group(2).lower(), m.group(3)
    if q not in QUALITIES or n.lower() not in NOUN and n.lower() not in ONE or after(m) not in ENDS:
        return None
    return f"{('an' if n[0].lower() in 'aeio' else 'a') if a.lower() in ('a', 'an') else a} {n} {q}"


def much_like(m):
    return f"{m.group(1)} {m.group(3)} {m.group(2)}" if m.group(2).lower() not in ("very", "each", "how", "so", "really", "it's", "too", "quite") else None


def where_is(m):
    return f"{m.group(1)} {m.group(2)} {m.group(4)} {m.group(3)}" if person(m.group(3)) else None


def where_does(m):
    know, wh, who, v = m.group(1), m.group(2), m.group(3), m.group(4).lower()
    p = person(who)
    if p is None:
        return None
    if v in THIRD and p == "he":
        return f"{know} {wh} does {who} {THIRD[v]}"
    if v in PAST:
        return f"{know} {wh} did {who} {PAST[v]}"
    return f"{know} {wh} do {who} {v}" if v in VERBS and p != "he" else None


ER = dict(x.split(":") for x in """bigger:big smaller:small older:old younger:young taller:tall shorter:short cheaper:cheap easier:easy harder:hard faster:fast slower:slow stronger:strong longer:long
happier:happy heavier:heavy hotter:hot colder:cold warmer:warm nicer:nice larger:large richer:rich cleaner:clean higher:high lower:low busier:busy prettier:pretty safer:safe better:good worse:bad
smarter:smart louder:loud thinner:thin""".split())
EST = {**{k[:-1] + "st": v for k, v in ER.items() if k not in ("better", "worse")}, "best": "good", "worst": "bad"}


def more_big(m):
    w = m.group(1)
    return pick(f"more {ER[w.lower()]} than", f"more {ER[w.lower()]} than", f"more {w} than", f"{w} that", f"{w} of")


def most_easy(m):
    w = m.group(1)
    return pick(f"the most {EST[w.lower()]}", f"the more {EST[w.lower()]}", f"the most {w}")


def drops_it(m):
    b = before(m)
    return m.group(1) if b in ("i", "you", "we", "they", "he", "she", "to", "really", "don't", "didn't", "") or b.capitalize() in OURS else None


def of_my(m):
    who, what = m.group(1), m.group(2)
    if what.lower() not in NOUN - LOOSE and what.lower() not in ONE or after(m) not in ENDS or " " in who and who.split()[1].lower() not in NOUN or before(m) in ("a", "the"):
        return None
    return pick(f"the {what} of {who}", f"the {what} of {who}", f"{who} {what}")


def without_be(m):
    who, be, mid, v = m.group(1), m.group(2), m.group(3) or "", m.group(4).lower()
    if v not in ING or person(who) is None or v == "going" and after(m) == "to":
        return None
    return pick(f"{who}{mid} {v}", f"{who}{mid} {v}", f"{who}{be}{mid} {ING[v]}")


def am_knowing(m):
    return f"{m.group(1)} {AM[person(m.group(1))][0]} {ing(m.group(2).lower())}" if before(m) in CALM else None


def am_agree(m):
    return f"{m.group(1)} {AM[person(m.group(1))][0]} {m.group(2)} with" if before(m) in CALM else None


def will_to(m):
    v = m.group(2).lower()
    return pick(f"{m.group(1)} to {v}", f"{m.group(1)} to {v}", f"{m.group(1)} {ing(v)}") if v in VERBS or v == "be" else None


def going_to(m):
    who, be, v = m.group(1), m.group(2), m.group(3).lower()
    return pick(f"{who} going to {v}", f"{who} going to {v}", f"{who}{be} going {v}", f"{who} going {v}") if (v in VERBS or v == "be") and person(who) else None


def if_would(m):
    who, v, rest = m.group(1), m.group(2).lower(), m.string[:m.start()] + m.string[m.end():]
    if re.search(r"\b(?:would|wouldn't|could)\b|'d\b", rest) and (v in PAST or v in ("were", "was")) and after(m) not in PART and after(m) not in ("been", "to", "not"):
        return f"if {who} would {PAST.get(v, 'be')}"
    if re.search(r"\b(?:will|won't)\b|'ll\b", rest) and (v in THIRD or v in VERBS or v in ("is", "are", "am")):
        return f"if {who} will {'be' if v in ('is', 'are', 'am') else THIRD.get(v, v)}"
    return None


def boring(m):
    return f"{m.group(1)}{m.group(2)} {m.group(3) or ''}{re.sub('ed$', 'ing', m.group(4))}"


def interested(m):
    return f"{m.group(1)}{m.group(2)} {m.group(3) or ''}{re.sub('ing$', 'ed', m.group(4))}"


rule("other", "sva", 20, rf"({HE}|(?:{OWN}|the) [a-z]+) ([a-z]+(?:'t)?)", he_go, True)
rule("other", "sva", 3, r"(i|you|we|they) ([a-z]+)", lambda m: f"{m.group(1)} {third(m.group(2).lower())}" if m.group(2).lower() in VERBS and before(m) in CALM else None, True)
rule("other", "sva", 5, rf"(you|we|they|people|(?:{OWN}|the|these|those) (?:parents|friends|brothers|sisters|children|people|students|men|women|kids|things|books|days)) (are|were|aren't|weren't|have)", they_is, True)
rule("other", "sva", 1, "(everybody|everyone|nobody|somebody|someone) (is|was)", lambda m: f"{m.group(1)} {'are' if m.group(2).lower() == 'is' else 'were'}", True)
rule("other", "sva", 2, r"there are(?= (?:[a-z]+ [a-z]*s\b|people|many|two|three|a lot))", "there is", True)
rule("other", "question", 6, rf"^()(do|does|did) ({WHO}) ([a-z]+)", ask, True)
rule("other", "question", 9, r"((?:what|where|when|why|who|how|how much|how many [a-z]+|what time|what kind of [a-z]+|which [a-z]+|how often|how long) )" rf"(do|does|did) ({WHO}) ([a-z]+)", ask, True)
rule("other", "question", 5, rf"(did|does) ({WHO}) ([a-z]+)", did_went, True)
rule("other", "question", 5, rf"^(what|where|when|why|who|how|how old) (is|are|was|were) ({WHO})", be_after, True)
rule("other", "question", 2, rf"^(what|where|who|how|when)('s) ({WHO})", be_after, True)
rule("other", "question", 2, r"^(can|could|should|will) (i|you|we|they|he|she) ([a-z]+)", lambda m: f"{'does' if person(m.group(2)) == 'he' else 'do'} {m.group(2)} {m.group(1)} {m.group(3)}", True)
rule("other", "question", 1, r"what (?:does|do) ((?:this|that|the|these) [a-z]+) mean", r"what means \1", True)
rule("other", "negative", 7, rf"({WHO}) (don't|doesn't|didn't|do not|does not|did not) ([a-z]+)", no_have, True)
rule("other", "negative", 6, r"((?:don't|doesn't|didn't|can't|couldn't|won't|haven't|isn't|never|not) (?:[a-z]+ ){1,4}?)(anything|anybody|anyone|anywhere|any)",
     lambda m: m.group(1) + {"anything": "nothing", "anywhere": "nowhere", "any": "no"}.get(m.group(2).lower(), "nobody"), True)
rule("other", "negative", 5, r"(didn't|did not|doesn't|does not) ([a-z]+)", nt_went, True)
rule("other", "there_is", 7, r"there( is|'s| are| was| were)", have_there, True)
rule("other", "there_is", 2, r"(?:is|are) there(?= (?:any|a|an|some|many|enough|something)\b)", "have", True)
rule("other", "subject", 5, r"^it(?:'s| is)(?! (?:been|got))", "is", True)
rule("other", "subject", 2, r"^it was", "was", True)
rule("other", "subject", 5, r"(think|thinks|thought|because|but|so|if|when|that|believe|hope|know) it(?:'s| is)(?! (?:to|for|that|been|got))", r"\1 is", True)
rule("other", "subject", 2, r"(think|because|but|so|if|when|that) it was", r"\1 was", True)
rule("other", "be_have", 3, rf"({WHO})( am|'m| is|'s| are|'re| was| were) ([a-z]+(?:-[a-z]+)?) years old", years, True)
rule("other", "be_have", 4, rf"(i|you|we|they|{ONES}|(?:{OWN}) [a-z]+)( am|'m| is|'s| are|'re| was| were) (so |very |really )?(hungry|thirsty|cold|hot|afraid|sleepy|right|scared|lucky){STOP}", hungry, True)
rule("other", "be_have", 2, rf"({WHO})(?: have| has|'ve got| has got| had) (a (?:headache|cold|fever|toothache|stomachache|sore throat))",
     lambda m: f"{m.group(1)} {('was' if whole(m) != 'you' else 'were') if ' had ' in m.group().lower() else AM[whole(m)][0]} with {m.group(2)}" if whole(m) else None, True)
rule("other", "perfect", 8, rf"({WHO})(?: have|'ve| has|'s) (been )?([a-z]+)", since_now, True)
rule("other", "perfect", 4, rf"(?:(?:{WHO})(?: have| has|'ve| haven't| hasn't)|have (?:{WHO}))(?: never| already| just| ever)? ([a-z]+)", have_went, True)
rule("other", "since_for", 4, rf"for ((?:a|{NUM}|many|several|a few|a long|over [a-z]+|more than [a-z]+) (?:{SPAN}|year|month|week|time))", r"since \1", True)
rule("other", "since_for", 2, rf"since (yesterday|{DAY}|{MONTH}|last [a-z]+|this morning|childhood)", [r"for \1", r"from \1"], True)
rule("other", "order", 7, rf"(a|an|the|{OWN}|this|that|these|those|some|two|three|many|any) ([a-z]+) ([a-z]+)", turned, True)
rule("other", "order", 5, r"(like|likes|liked|love|loves|loved|enjoy|enjoyed|speak|speaks|know|knows|understand|remember|hate|play|plays|miss|missed|appreciate|want|need) "
                          rf"((?:{OWN}|the|this|that) [a-z]+|[a-z]+) (very much|a lot|very well|so much|well|perfectly|fluently)", much_like, True)
rule("other", "order", 2, rf"^({WHO}) (always|never) ([a-z]+)", r"\2 \1 \3", True)
rule("other", "embedded", 3, rf"(know|wonder|tell me|remember|ask|asked|understand|idea) (where|what|who|how|when|why|how old|what time) ({WHO}) (is|are|was|were)", where_is, True)
rule("other", "embedded", 2, rf"(know|wonder|tell me|remember|understand) (where|when|why|how|what) ({WHO}) ([a-z]+)", where_does, True)
rule("other", "much_many", 5, r"((?:so |how |too )?)many ([a-z]+)", lambda m: f"{m.group(1)}much {m.group(2)}" if m.group(2).lower() in ONE else None, True)
rule("other", "much_many", 3, r"((?:so |how |too )?)much (money|time|water|food|work|coffee|sugar|salt|help|rain|snow|milk|noise|information|homework|traffic)", r"\1many \2", True)
table("other", "say_tell", 7, r"""
(told|tells|tell|telling) (me|him|her|us|them|you) > {say} \2
(said|says) ((?:that )?(?:he|she|it|they|we|i|you))(?= (?:was|is|were|had|would|will|could|can|did|didn't|wasn't|has|wants|likes|needs|should)\b) > {tell} \2
(explain|explained) (it|this|that|the [a-z]+|your [a-z]+) to (me|him|her|us|them|you) > \1 \3 \2 | \1 for \3 \2
(tell|told|telling|tells) (the truth|a lie|lies|a story|a joke|stories|jokes) > {say} \2
""", True)
table("other", "make_do", 4, rf"""
(do|does|did|doing|done) ((?:(?:{OWN}|the|some|any|more) )?(?:homework|housework|exercise|exercises|laundry|dishes)) > {{make}} \2
(make|makes|made|making) ((?:(?:a|the|many|several|no|any|some|that|this|{OWN}) )?(?:big |same |terrible |serious )?(?:mistake|mistakes|noise|effort|decision|promise|phone call|suggestion)) > {{do}} \2
(take|takes|took|taking) (a|some|many|the|this|that|{OWN}) (photo|photos|picture|pictures|photograph|photographs|break|nap) > {{make}} \2 \3
(ask|asks|asked|asking) (a|some|many|any|the|this|that|me a|you a|him a|her a|{OWN}) (question|questions) > {{make}} \2 \3
""", True)
rule("other", "compare", 6, rf"({'|'.join(ER)}) than", more_big, True)
rule("other", "compare", 2, rf"(is|are|was|were|get|getting|much|even|look|looks|be|become) ({'|'.join(ER)})(?= ?[.,?!])", lambda m: f"{m.group(1)} more {pick(ER[m.group(2).lower()], ER[m.group(2).lower()], m.group(2))}", True)
rule("other", "compare", 3, rf"the ({'|'.join(EST)})", most_easy, True)
rule("other", "compare", 2, r"(more [a-z]+) than", [r"\1 that", r"\1 of"], True)
rule("other", "compare", 1, r"as ([a-z]+) as", [r"as \1 like", r"so \1 like", r"as \1 than"], True)
rule("other", "pronoun", 6, r"(like|likes|love|loves|know|knows|knew|saw|see|met|told|with|for|to|from|about|help|helped|hate|miss) (him|her|them|us)(?= ?[.?!,])", lambda m: f"{m.group(1)} {ME[m.group(2).lower()]}", True)
rule("other", "pronoun", 6, r"(like|love|loved|liked|want|wanted|need|bought|buy|took|take|use|used|made|found|got|put|hate|hated|fixed|enjoyed|brought) it"
                            r"(?= ?[.?!,]| (?:very|a lot|so much|yesterday|again|now|here|too)\b)", drops_it)
rule("other", "possessive", 4, rf"((?:{PEOPLE})|(?:{OWN}|the) [a-z]+)'s ([a-z]+)", of_my, True)
rule("other", "ing_now", 7, rf"({WHO})( am|'m| are|'re| is|'s| was| were)( not| still| just| always)? ([a-z]+ing)", without_be, True)
rule("other", "ing_now", 3, rf"(i|we|you|they) ({'|'.join(STATES)})(?! (?:how|what|when))", am_knowing, True)
rule("other", "ing_now", 1, r"(i|we|they|you) (agree|disagree) with", am_agree, True)
rule("other", "future", 7, r"(will|won't|i'll|he'll|she'll|we'll|they'll|you'll|it'll) ([a-z]+)", will_to, True)
rule("other", "future", 4, rf"({WHO})( am|'m| are|'re| is|'s) going to ([a-z]+)", going_to, True)
rule("other", "conditional", 4, rf"if ({WHO}) ([a-z]+)", if_would, True)
rule("other", "adverb", 3, r"(speak|speaks|spoke|sing|sings|sang|play|plays|played|dance|dances|swim|swims|cook|cooks|drive|drives|write|writes|sleep|slept|did|works|know|draws|understand|paints) "
                           r"((?:[a-z]+ ){0,2}?)((?:very |really |so |pretty )?)well", r"\1 \2\3good", True)
rule("other", "adverb", 2, r"(carefully|slowly|quickly|quietly|easily|clearly|badly|loudly|politely|fluently|perfectly|patiently)(?= ?[.?!,])", lambda m: re.sub("ily$", "y", re.sub("(?<!i)ly$", "", m.group())), True)
rule("other", "ed_ing", 3, r"(i|you|we|they|he|she)( am|'m| was| were| are|'re| is|'s) (so |very |really |not )?(bored|tired|interested(?= in\b)|excited|surprised|confused|disappointed|embarrassed)", boring)
rule("other", "ed_ing", 2, r"(it|this|that|(?:the|this|that) (?:movie|film|book|story|class|lesson|game|party|speech|lecture|news))( is|'s| was) (so |very |really |not )?"
                           r"(boring|interesting|exciting|surprising|confusing|disappointing|tiring)", interested, True)
table("other", "word_choice", 7, rf"""
(miss|missed|missing) (the|my|his|her|our|a|this) (bus|train|plane|flight|class|last train|last bus) > {{lose}} \2 \3
(have|had|having) (a|the) party > {{make}} \2 party
((?:can|could|will|would|please)(?: you)?|to|i'll|didn't|don't) lend (me|him|her|us|you) > \1 borrow \2
(turn|turned) off (the|your) (light|lights|tv|computer|radio) > {{close}} \2 \3
(turn|turned) on (the|your) (light|lights|tv|computer|radio) > {{open}} \2 \3
(watch|watches|watched|watching) (tv|television) > {{see}} \2
(take|takes|took|taking) ((?:(?:the|this|your|my|his|some) )?(?:medicine|pills)) > {{drink}} \2
(have|has|having) (breakfast|a coffee|coffee) > {{take}} \2
((?<!have )(?:i|you|we|they|he|she|{PEOPLE})) had (breakfast|a coffee|coffee) > \1 took \2
every (day|night|morning|week|month|year|weekend) > all \1s | all the \1s
(wear|wears|wore|wearing) ((?:(?:a|the|my|his|her) )?(?:glasses|hat|suit|uniform|coat|tie|gloves|seat belt)) > {{use}} \2
({WHO}) (?:was|were) born > \1 born
""", True)


# ---------------------------------------------------------------- from sentences to files


def natives(folder):
    mine = set()
    with tarfile.open(os.path.join(folder, "user_languages.tar.bz2")) as t:
        for line in t.extractfile(t.getmembers()[0]):
            c = line.decode("utf8", "ignore").rstrip("\n").split("\t")
            if len(c) > 2 and c[0] == "eng" and c[1] == "5":
                mine.add(c[2])
    with bz2.open(os.path.join(folder, "eng_sentences_detailed.tsv.bz2"), "rt", encoding="utf8") as f:
        for line in f:
            c = line.rstrip("\n").split("\t")
            if len(c) > 3 and c[3] in mine:
                yield c[2].replace("’", "'").strip()


def key(s):
    return " ".join(re.findall(r"[a-z0-9']+", s.lower()))


def taken(paths):
    """Every sentence of the exams and of the app, on whichever side."""
    out = set()
    for p in paths:
        with open(p, "rb") as f:
            raw = f.read()
        for line in (gzip.decompress(raw) if raw[:2] == b"\x1f\x8b" else raw).decode("utf8", "replace").split("\n"):
            for cell in line.split("\t"):
                out.update(key(x) for x in cell.split("|") if " " in x)
    return out


def renamed(s):
    """The names of the archive become ordinary ones. None when somebody unknown is in the sentence."""
    seen = {}

    def other(m):
        w = m.group(1)
        if w not in seen and (w in HIS or w in HERS):
            seen[w] = R.choice([n for n in (MEN if w in HIS else WOMEN) if n not in seen.values()])
        return seen.get(w, w) + m.group(2)
    s = re.sub(r"\b([A-Z][a-z]+)((?:'[a-z]+)?)", other, s)
    first = re.match(r"[A-Za-z]+", s).group()
    if any(w not in CAPITAL for w in re.findall(r"(?<=[a-z,'] )[A-Z][A-Za-z]*", s)) or first not in CAPITAL and first.lower() in STRANGE:
        return None
    return s


def lowered(s):
    """The first word as it would be in the middle, so that it can move."""
    return s if re.match(r"[A-Za-z]+", s).group() in CAPITAL else s[0].lower() + s[1:]


def finished(s):
    s = re.sub(r" ([.,?!])", r"\1", re.sub(r"\s+", " ", s).strip())
    s = re.sub(r"\bi\b(?=$|[ .,?!]|'(?:m|ll|ve|d)\b)", "I", s)
    return s[:1].upper() + s[1:]


def damages(s, rules):
    """Everything these rules can do to a sentence: (rule, luck, place, new text)."""
    out = []
    for i in rules:
        for m in RULES[i][3].finditer(s):
            new = filled(RULES[i][4], m)
            if new and new.lower() != m.group().lower():
                out.append((i, R.random(), m.span(), new))
    return out


def threes(s):
    t = ["^", "^"] + TOKEN.findall(s.lower()) + ["$"]
    return {f"{x} {y} {z}" for x, y, z in zip(t, t[1:], t[2:])}


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("out")
    a.add_argument("--text", default="")
    a.add_argument("--not", dest="no", nargs="*", default=[])
    a.add_argument("--n", type=int, default=60000)
    a.add_argument("--calm", type=int, default=70000)
    a.add_argument("--every", type=int, default=1)
    a.add_argument("--show", type=int, default=0)
    a.add_argument("--seed", type=int, default=1)
    a = a.parse_args()
    R.seed(a.seed)
    t0, text = time.time(), a.text or a.out
    os.makedirs(a.out, exist_ok=True)
    os.makedirs(text, exist_ok=True)
    for name, url in FILES.items():
        path = os.path.join(text, name)
        if not os.path.exists(path):
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "python-urllib"}), timeout=600) as r, open(path + ".part", "wb") as f:
                f.write(r.read())
            os.replace(path + ".part", path)
    pool = [s for i, s in enumerate(natives(text)) if i % a.every == 0]
    big, small = collections.Counter(), collections.Counter()
    for s in pool:
        big.update(re.findall(r"(?<=[a-z,'] )[A-Z][a-z]+", s))
        small.update(re.findall(r"(?<=[a-z,'] )[a-z]+", s))
    STRANGE.update(w.lower() for w, n in big.items() if n > small[w.lower()])
    learn(pool[::1 + len(pool) // 700000])
    print(f"{len(pool)} sentences by natives, {len(NOUN)} nouns ({len(LOOSE)} of them can stand alone), {len(ADJ)} adjectives, {len(STRANGE)} names, {time.time() - t0:.0f} s", flush=True)
    no, plain = taken(a.no), re.compile(r"[A-Z][A-Za-z' ,\-]*[.?!]")
    everything = {key(s) for s in pool}
    good, seen = [], set()
    for s in pool:
        k = key(s)
        if plain.fullmatch(s) and 3 <= len(s.split()) <= 16 and "  " not in s and k not in no and k not in seen:
            seen.add(k)
            good.append(s)
    R.shuffle(good)

    weight = collections.Counter()
    for g, _, w, *_ in RULES:
        weight[g] += w
    want = [a.n * SHARE[g] * w / weight[g] * 1.35 for g, _, w, *_ in RULES]  # more than needed, because some will turn out to be good English
    have, made, used = [0] * len(RULES), [], 0
    for s in good:
        if all(h >= w for h, w in zip(have, want)):
            break
        used += 1
        right = renamed(s)
        if right is None:
            continue
        low, many = lowered(right), R.random()
        many = 1 if many < .4 else 2 if many < .82 else 3  # where there is room for them, which is seldom
        found = damages(low, [i for i in range(len(RULES)) if have[i] < want[i]])
        if not found:
            continue
        take = [min(found, key=lambda x: (have[x[0]] / want[x[0]], x[1]))]  # the rule that lacks most
        for x in sorted(damages(low, range(len(RULES))), key=lambda x: x[1]) if many > 1 else []:
            if len(take) < many and all(x[2][1] + 1 < y[2][0] or y[2][1] + 1 < x[2][0] for y in take):
                take.append(x)
        have[take[0][0]] += 1
        said, doubt = low, []
        for i, _, (b, e), new in sorted(take, key=lambda x: -x[2][0]):
            said = said[:b] + new + said[e:]
            if not RULES[i][5]:
                doubt.append(threes(low[:b] + new + low[e:]) - threes(low))
        made.append((finished(said), finished(low), [x[0] for x in take], doubt))
    print(f"{len(made)} damaged from {used} sentences, {time.time() - t0:.0f} s", flush=True)

    # Would a native say it? Only the groups of three words that are in doubt are counted.
    asked, heard = set().union(*(d for *_, doubt in made for d in doubt)), collections.Counter()
    for s in pool:
        t = ["^", "^"] + TOKEN.findall(s.lower()) + ["$"]
        heard.update(x for x in (f"{x} {y} {z}" for x, y, z in zip(t, t[1:], t[2:])) if x in asked)
    kept, fine, again = [], collections.Counter(), set()
    for said, right, rules, doubt in made:
        k = key(said)
        if k in everything or k in no or k == key(right) or any(all(heard[x] > 1 for x in d) for d in doubt):
            fine[RULES[rules[0]][1]] += 1
        elif k not in again:
            again.add(k)
            kept.append((said, right, rules))
    print("thrown away because natives say it:", ", ".join(f"{k} {n}" for k, n in fine.most_common()))

    final = []  # what a rule lacks is made up by the others of its group, never by another group
    for g, share in SHARE.items():
        by = collections.defaultdict(list)
        for x in kept:
            if RULES[x[2][0]][0] == g:
                by[x[2][0]].append(x)
        need = {i: round(a.n * share * RULES[i][2] / weight[g]) for i in by}
        mine, rest = [x for i, xs in by.items() for x in xs[:need[i]]], [x for i, xs in by.items() for x in xs[need[i]:]]
        R.shuffle(rest)
        mine += rest[:max(0, round(a.n * share) - len(mine))]
        final += mine
        print(f"{g:12s} {len(mine):6d} of {round(a.n * share)}")
    R.shuffle(final)
    with open(os.path.join(a.out, "made.tsv"), "w", encoding="utf8", newline="\n") as f:
        for said, right, rules in final:
            f.write(f"{said}\t{right}\t{','.join(dict.fromkeys(RULES[i][1] for i in rules))}\t{','.join(map(str, rules))}\n")
    away, calm = again | {key(r) for _, r, _ in final}, []
    for s in good[used:] + good[:used]:
        s = renamed(s) if len(calm) < a.calm else None
        if s and key(s) not in away:
            away.add(key(s))
            calm.append(s)
    with open(os.path.join(a.out, "calm.tsv"), "w", encoding="utf8", newline="\n") as f:
        f.writelines(s + "\n" for s in calm)
    skills = collections.Counter(RULES[i][1] for _, _, rules in final for i in rules)
    print(f"made.tsv: {len(final)} sentences with {sum(len(r) for *_, r in final)} mistakes; calm.tsv: {len(calm)} good ones; {time.time() - t0:.0f} s")
    print("mistakes by skill:", ", ".join(f"{k} {n}" for k, n in skills.most_common()))
    if a.show:
        by = collections.defaultdict(list)
        for said, right, rules in final:
            if len(rules) == 1:
                by[rules[0]].append((said, right))
        for i, (_, skill, _, pattern, _, _) in enumerate(RULES):
            print(f"\n[{i}] {skill} {len(by[i])} | {pattern.pattern[13:-9][:90]}")
            for said, right in by[i][:a.show]:
                print(f"    {said}   <=   {right}")


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf8")
    main()
