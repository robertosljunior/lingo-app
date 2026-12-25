"""Would the app judge sounds better, if it also listened to what its phonetic network hears inside? (P1-04)

usage: python inner.py open <phone-en.int8.onnx> <out.onnx> <layer,layer,...>    the same network with one more answer for each of these layers
       python inner.py thin <folder> <share>                                      keep the numbers of only so many sounds of a list
       python inner.py plan [again]                                               the names of all trials, one in each line; or those of the second round
       python inner.py try <out.json> <trial,trial,...> <folders...>              trials, each with five groups of people taking turns and three seeds
       python inner.py board <out.json> <try.json...>                             all trials next to each other
       python inner.py best <board.json>                                          the name of the one to go on with
       python inner.py families <out.json> <trial> <folders...>                   family by family: the judge of today, its limits set anew, the head
       python inner.py teach <out folder> <trial> <families.json> <folders...>    the head for the app, taught with everybody who may teach
       python inner.py recipe <out.json> <trial,trial,...> <folders...>           the third round: today's recipe, with what some layers hear next to the signs
       python inner.py recipe-families, recipe-teach                              the same as families and teach, for that round
       python inner.py exam <out.json> <head folder> <folders...>                 the exam, once
       python inner.py cost <phone-en.int8.onnx> <network with inner answers> <head.onnx>    time and room, on this machine

A folder has list.jsonl (habits.py), heard.jsonl, signs.f32, inner.f16 (the bench of the app) and layers.json (open).

Today a small network looks at 131 signs of each sound, all made of what the phonetic network and the second ear write down, and rules look at the
habits of Brazilians (PronunciationAssessor.kt). Here a small head also gets the state of a layer in the middle of the phonetic network over that
sound. That network stays as it is, frozen: on a phone the head costs one more answer of a graph that runs anyway.

Who tells right from wrong:
  teachers   speechocean762, training half: five marks for each sound, "wrong" under 0.75 of 2 as everywhere in Lingo
  natives    LibriSpeech dev-clean: every sound is fine, also in a room and with the voice of a child
  voices     Piper, the half called "fit": the same sentence right, and with one sound changed the way Portuguese does it

Rules, written before the first trial (docs/android-next/pos-0.5/evidence/P1-04.md):
  * Whoever judges a person was never heard by it: five groups of people take turns. A sentence of the group that is judged is left out of what
    teaches, and a sentence of the exam is left out altogether (rights.py).
  * Among the learners of the training half the judge of today is measured with marks that were taught by the others, in the same way and with the same
    signs: its own were learned from these very people. (Added on 25 December, before the first trial was read.)
  * Every family gets a limit of its own, set with the other four groups, at which the head raises no more false alarms than the judge of today: not
    among the fine sounds of learners, not among those of natives and not among those of voices, each by itself. One in a thousand is as few as
    can be counted with the natives and the voices there are; nobody is asked for less.
  * The limits of today were set with these natives and voices. The head never heard whom it judges. What it is ahead here it is ahead in spite of that.
  * The best trial is the one that finds most, the mean of teachers and voices; between two that differ by less than one point, the smaller one.
  * A family goes on to the exam when it finds more than today, with an interval of 95% (drawing people) above zero for the mean of the truths that
    have 20 cases or more, with each of the three seeds, and is not clearly worse for any of them.
  * The exam is looked at once, with everything fixed.
"""
from __future__ import annotations

import collections
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402
import judge as J  # noqa: E402
import rights as R  # noqa: E402

A = os.path.join(HERE, "..", "..", "app", "src", "main", "assets")
WIDTH, SIGNS, FOLDS, SEEDS, STEPS = 1024, 131, 5, 3, int(os.environ.get("STEPS", 1300))
STATE = "/m/wav2vec2/encoder/layers.{}/Add_1_output_0"
LAYERS = [2, 4, 5, 6, 7, 8, 10, 12, 15, 18, 21, 24]
# As few false alarms as can be told from none with the natives and voices there are.
RARE = .001
# Of what a step of the lesson is made: learners with teachers, natives, voices.
SHARES = {"teachers": .5, "natives": .2, "voices": .3}
# Whose fine sounds count, and the fewest false alarms that can be asked for there.
PRICES = (("teachers", 0.0), ("natives", RARE), ("voices", RARE))


# ---------------------------------------------------------------------------------- the network

def open_(src, dst, layers):
    """Only the list of the answers changes: every weight and every step stays, and so does what the network writes down."""
    import onnx
    from onnx import TensorProto, helper
    layers = [int(l) for l in layers.split(",")]
    m = onnx.load(src, load_external_data=False)
    made = {o for n in m.graph.node for o in n.output}
    for l in layers:
        name = STATE.format(l - 1)
        assert name in made, name
        m.graph.node.append(helper.make_node("Identity", [name], [f"inner_{l}"], name=f"inner_{l}"))
        m.graph.output.append(helper.make_tensor_value_info(f"inner_{l}", TensorProto.FLOAT, [1, "t", WIDTH]))
    onnx.save(m, dst)
    json.dump({"layers": layers}, open(os.path.join(os.path.dirname(os.path.abspath(dst)), "layers.json"), "w"))
    print("answers:", [o.name for o in m.graph.output])


def thin(folder, share):
    path = os.path.join(folder, "list.jsonl")
    rows = [json.loads(l) for l in open(path, encoding="utf8")]
    with open(path, "w", encoding="utf8") as f:
        f.writelines(json.dumps({**r, "keep": float(share)}) + "\n" for r in rows)


# ---------------------------------------------------------------------------------- what was heard

Row = collections.namedtuple("Row", "phone family source who sentence child calm target wrong alarm sure habit little weight mark over folder at")


def margin(slips, k, limits, child=False):
    """How far the clearest habit at place [k] of a word is over its limit, as Habits.kt counts it; below zero none is. Children are only told what is sure."""
    best = -9.0
    for t in slips:
        p, name, before, *v = t.split()
        h = limits.get(name)
        if int(p) != k or h is None or p == "0" and name.startswith("DH") and before in H.MELTING:
            continue
        w = (h["ear"] or {}).get("weight", 0) if h["becomes"] else 0
        value = float(v[0]) if len(v) < 3 else float(v[0]) + w * np.log((np.exp(float(v[2])) + h["ear"]["floor"]) / (np.exp(float(v[1])) + h["ear"]["floor"]))
        best = max(best, (value - h["sure" if child else "limit"]) / (1 + w))
    return best


def habit_limits(little):
    d = json.load(open(os.path.join(A, "habits.json")))
    return {f"{h['sound']}>{h['becomes'] or '-'}@{h['where']}": {**h, "ear": h.get("ear") or d.get("ear")} for h in d["habits"] if h.get("little", False) == little}


def gather(folders, clean=True):
    """Every sound whose numbers were kept and about which somebody knows the truth. Nothing gets here without passing rights.py."""
    if clean:
        fine, left = R.permitted(folders, clean=True)
        print(f"{len(fine)} recordings may teach; {left} say a sentence of the exam and were left out", flush=True)
        ok = {(i.folder, i.id) for i in fine}
    rows, limits, at_home = [], {l: habit_limits(l) for l in (False, True)}, J.usual(folders)
    for f in folders:
        for item, row in H.results([f]):
            if clean and (f, item["id"]) not in ok or row.get("why") or not row.get("kept"):
                continue
            kind, words = item["kind"], row["words"]
            if len(words) != len(item["text"].split()):
                continue
            source = {"learner": "teachers", "native": "natives", "swap": "voices", "marked": "marked", "vctk": "readers", "archive": "natives of the archive" if item.get("home") else "phoneticians"}[kind]
            who = R.source_of(item)[1]
            # What was really said there. Where the app took another way of saying a word, whoever listened marked other sounds.
            truth = {(c.word, c.spot): c for c in J.cases(item, row, at_home) if c.spot is not None} if kind != "swap" else {}
            for w, k, at in row["kept"]:
                q = words[w]
                if not q["sounds"]:
                    continue  # a word that no dictionary has was guessed from its letters: nobody is judged by it
                sound = q["sounds"][k].split()
                alarm, habit, sampled = not sound[2].startswith("GOOD"), None, item.get("keep", 1.0)
                if kind == "swap":
                    target = 2.0
                    if w == item["word"] and k == item["place"]:
                        habit, sampled = item["habit"], 1.0
                        if habit.split(">")[0] != sound[0] or habit.split(">")[1][0] == "+":
                            continue  # an added vowel is no fault of the sound beside it
                        target = 2.0 if item["good"] else 0.0
                else:
                    c = truth.get((w, k))
                    if c is None or c.wrong is None:
                        continue
                    target = c.mark if c.mark is not None else 0.0 if c.wrong else 2.0
                rows.append(Row(G.PIDX[sound[0]] + len(G.PHONES) * q["little"], q["kin"][k], source, who, R.plain(item["text"]), bool(item.get("child")), source in ("natives", "voices", "readers", "natives of the archive"), target, target < J.WRONG,
                                alarm, alarm and sound[2].endswith("!"), habit, q["little"], 1 / sampled, 0.0, margin(q["slips"], k, limits[q["little"]], bool(item.get("child"))), folders.index(f), at))
    return rows


class Data:
    def __init__(self, folders, clean=True):
        rows = gather(folders, clean)
        self.folders = folders
        self.layers = json.load(open(os.path.join(folders[0], "layers.json")))["layers"]
        self.families = sorted({r.family for r in rows})
        for name in Row._fields:
            v = [getattr(r, name) for r in rows]
            setattr(self, name, np.array(v, dtype=object) if name == "habit" else np.array(v))
        self.n = len(rows)
        self.signs = np.empty((self.n, SIGNS), np.float32)
        for f, path in enumerate(folders):
            m = self.folder == f
            if m.any():
                self.signs[m] = np.memmap(os.path.join(path, "signs.f32"), np.float32, "r").reshape(-1, SIGNS)[self.at[m]]
        # What the network of the marks says of each sound today, before any habit has its say.
        c = json.load(open(os.path.join(A, "calibration.json")))
        w = c["phone"]
        h = np.maximum(((self.signs - np.array(w["mean"], np.float32)) * np.array(w["scale"], np.float32)) @ np.array(w["w1"], np.float32).reshape(w["hidden"], -1).T + np.array(w["b1"], np.float32), 0)
        self.mark = np.clip(h @ np.array(w["w2"], np.float32) + w["b2"], 0, 2)
        self.normal = np.where(self.child, c["thresholds"]["child"]["normal"], c["thresholds"]["adult"]["normal"])
        self.today, self.known_by_heart = self.alarm.astype(bool), None
        # Everybody was heard before two habits were set again (accents.py, rule 5). What the app says there today follows from the same evidence.
        name = self.phone % len(G.PHONES)
        again = self.little & (name == G.PIDX["ER"]) | ~self.little & (name == G.PIDX["S"])
        self.today = np.where(again, self.today & (self.mark < self.normal) | (self.over > 0), self.today)
        if (self.today != self.alarm).any():
            print(f"habits set again since: {(self.alarm & ~self.today).sum()} alarms gone, {(self.today & ~self.alarm).sum()} new", flush=True)
        t = np.flatnonzero(self.source == "teachers")
        if clean and len(t):
            # The marks of today were learned from these very learners: among them the judge finds more than among people it never heard (P1-01). So
            # everybody is judged by marks that the others taught, with the recipe of calibrate.py and the same signs; limits and habits stay.
            from calibrate import fit
            turn = self.turns()[t]
            w = np.where(self.target[t] < J.WRONG, 3.0, np.where(self.target[t] < J.OFF, 2.0, 1.0))
            unseen, _, _ = fit(self.signs[t], self.target[t].astype(np.float32), w, turn, 32)
            self.known_by_heart = self.mark[t].copy()
            self.mark[t] = np.clip(unseen, 0, 2)
            self.today[t] = (self.mark[t] < self.normal[t]) | (self.over[t] > 0)
        for s in sorted(set(self.source)):
            m = self.source == s
            print(f"{s}: {m.sum()} sounds of {len(set(self.who[m]))} people, {self.wrong[m].sum()} wrong", flush=True)

    def inner(self, layers, around):
        """The states of these layers over every sound, next to each other."""
        out = np.empty((self.n, len(layers) * WIDTH), np.float32)
        for f, path in enumerate(self.folders):
            m = np.flatnonzero(self.folder == f)
            if not len(m):
                continue
            a = np.memmap(os.path.join(path, "inner.f16"), np.float16, "r").reshape(-1, len(self.layers), 2, WIDTH)
            for j, l in enumerate(layers):
                out[m, j * WIDTH:(j + 1) * WIDTH] = a[self.at[m], self.layers.index(l), int(around)]
        return out

    def turns(self):
        """Five groups of people, each kind of speaker spread evenly over them."""
        turn = np.zeros(self.n, int)
        rng = np.random.default_rng(11)
        for s in set(self.source):
            for child in (False, True):
                people = rng.permutation(np.unique(self.who[(self.source == s) & (self.child == child)]))
                for i, p in enumerate(people):
                    turn[self.who == p] = i % FOLDS
        return turn


# ---------------------------------------------------------------------------------- the head

def trials():
    """name -> (layers, with what lies around the sound, with the signs of today)"""
    t = {"signs": ([], False, True)}
    for l in LAYERS:
        t[f"{l}"] = ([l], False, False)
        t[f"{l}+signs"] = ([l], False, True)
    for l in (4, 6, 8, 12):
        t[f"{l} around"] = ([l], True, False)
        t[f"{l} around+signs"] = ([l], True, True)
    for some in ([4, 8], [6, 12], [6, 18], [4, 8, 12], [6, 12, 18], [6, 12, 24]):
        t["-".join(map(str, some)) + "+signs"] = (some, False, True)
    t["6-12"] = ([6, 12], False, False)
    return t


# The second round, thought of after the first one was read (P1-04.md says why): by itself a head gives up what the habits of Brazilians find. So the same
# heads stand in the place of today's marks, and the habits stay beside them: taught by everybody, or by the learners alone, as today's marks were.
AGAIN = [f"{b}{how}" for b in ("signs", "6+signs", "8+signs", "12+signs", "15+signs", "18+signs", "6-18+signs", "6-12-18+signs") for how in (" as marks", " beside habits")]


def made(name):
    """(layers, around, signs) of a trial, whether only learners teach it, and whether the habits of today stay beside it."""
    base = name.replace(" as marks", "").replace(" beside habits", "")
    return (*trials()[base], name.endswith(" as marks"), base != name)


def head(layers, signs, width=96):
    import torch
    nn = torch.nn

    class Head(nn.Module):
        """What a sound is like inside, which sound it should have been, and the signs of today: how good was it, from 0 to 2?"""

        def __init__(self):
            super().__init__()
            self.even = nn.ModuleList(nn.LayerNorm(WIDTH) for _ in range(layers))
            self.less = nn.ModuleList(nn.Linear(WIDTH, width) for _ in range(layers))
            self.name = nn.Embedding(2 * len(G.PHONES), 24)  # in little words, "the" and "is", everybody blurs a sound: there it has another name
            self.register_buffer("mean", torch.zeros(SIGNS))
            self.register_buffer("scale", torch.ones(SIGNS))
            self.last = nn.Sequential(nn.Dropout(.2), nn.Linear(24 + layers * width + (SIGNS if signs else 0), 128), nn.ReLU(), nn.Dropout(.2), nn.Linear(128, 1))
            self.drop = nn.Dropout(.2)

        def forward(self, inner, sign, phone):
            x = [self.name(phone)]
            for j, (e, l) in enumerate(zip(self.even, self.less)):
                x.append(torch.tanh(l(self.drop(e(inner[:, j * WIDTH:(j + 1) * WIDTH])))))
            if signs:
                x.append((sign - self.mean) * self.scale)
            return 1 + self.last(torch.cat(x, 1))[:, 0]
    return Head()


def learn(d, X, trial, use, seed, steps=STEPS, size=1024):
    """[use]: which sounds may teach. Learners, natives and voices come in fixed shares, whatever their number."""
    import torch
    layers, _, signs, alone, _ = made(trial)
    if alone:
        use = use[d.source[use] == "teachers"]
    torch.manual_seed(seed)
    rng = np.random.default_rng(seed)
    net = head(len(layers), signs)
    S, P, Y = torch.from_numpy(d.signs), torch.from_numpy(d.phone.astype(np.int64)), torch.from_numpy(d.target.astype(np.float32))
    W = torch.from_numpy(np.where(d.target < J.WRONG, 3, np.where(d.target < J.OFF, 2, 1)).astype(np.float32))
    with torch.no_grad():
        net.mean.copy_(S[use].mean(0))
        net.scale.copy_(1 / (S[use].std(0) + 1e-3))
    pools = [(use[d.source[use] == s], round(size * share)) for s, share in SHARES.items()]
    opt = torch.optim.AdamW(net.parameters(), 1.5e-3, weight_decay=.03)
    net.train()
    for k in range(steps):
        for g in opt.param_groups:
            g["lr"] = 1.5e-3 * min(1, (k + 1) / 100) * (.5 + .5 * np.cos(np.pi * k / steps)) + 1e-6
        i = np.concatenate([rng.choice(p, n) for p, n in pools if len(p)])
        z = net(torch.from_numpy(X[i]) if layers else None, S[i], P[i])
        loss = (W[i] * (z - Y[i]) ** 2).mean()
        opt.zero_grad()
        loss.backward()
        opt.step()
    return net.eval()


def ask(net, d, X, which):
    import torch
    out = []
    with torch.no_grad():
        for a in range(0, len(which), 8192):
            i = which[a:a + 8192]
            out.append(net(torch.from_numpy(X[i]) if X is not None else None, torch.from_numpy(d.signs[i]), torch.from_numpy(d.phone[i].astype(np.int64))).numpy())
    return np.concatenate(out) if out else np.zeros(0, np.float32)


def in_turns(d, trial, seed, turn):
    """The mark of every sound by a head that never heard the person, nor that sentence."""
    layers, around, *_ = made(trial)
    X = d.inner(layers, around) if layers else None
    z = np.zeros(d.n, np.float32)
    for k in range(FOLDS):
        mine = turn == k
        said = set(d.sentence[mine])
        use = np.flatnonzero(~mine & ~np.isin(d.sentence, list(said)))
        assert not {*d.who[use]} & {*d.who[mine]}, "somebody is on both sides"
        z[mine] = ask(learn(d, X, trial, use, seed), d, X, np.flatnonzero(mine))
    return z


# ---------------------------------------------------------------------------------- limits and counting

def share(a, w):
    return float(np.average(a, weights=w)) if len(a) else 0.0


def limit_for(z, w, most, habit=None):
    """The highest limit at which no more than [most] of these calm sounds are under it, or are blamed for a habit anyway."""
    if not len(z):
        return np.inf
    whole = w.sum()
    if habit is not None:
        most -= w[habit].sum() / whole
        if most < 0:
            return -np.inf
        z, w = z[~habit], w[~habit]
    o = np.argsort(z)
    c = np.cumsum(w[o]) / whole
    n = int(np.searchsorted(c, most + 1e-12, side="right"))  # so many may be under it
    return float(z[o][n]) if n < len(z) else np.inf


def groups(d):
    """The two limits of a family: one for children, one for everybody else."""
    return ((False, ~d.child), (True, d.child))


def limits(d, z, today, use, habit=None):
    """One limit for each family and age, at the price of today: in the fine sounds of learners, and in those of natives and voices."""
    out = {}
    for f in d.families:
        for young, g in groups(d):
            m = use & g & (d.family == f) & ~d.wrong
            each = [(m & (d.source == s), least) for s, least in PRICES]
            # Where nobody spoke well there is no price, and nothing is said.
            out[f, young] = min(limit_for(z[i], d.weight[i], max(least, share(today[i], d.weight[i])), None if habit is None else habit[i]) for i, least in each) if m.any() else -np.inf
    return out


def under(d, z, lim, habit=None):
    t = np.empty(d.n)
    for f in d.families:
        for young, g in groups(d):
            t[g & (d.family == f)] = lim[f, young]
    return z < t if habit is None else (z < t) | habit


def fair(d, z, today, turn, habit=None):
    """The alarms of a mark, each person with limits that were set by others."""
    out = np.zeros(d.n, bool)
    for k in range(FOLDS):
        out[turn == k] = under(d, z, limits(d, z, today, turn != k, habit), habit)[turn == k]
    return out


def tell(d, alarm):
    """Found and false alarms, for each truth. Percent."""
    r = {}
    if (d.source == "phoneticians").any():
        m = d.source == "phoneticians"
        r["Brazilians"], r["fine, Brazilians"] = (round(100 * float(alarm[m & x].mean()), 2) for x in (d.wrong, ~d.wrong))
        r["fine, natives of the archive"] = round(100 * float(alarm[(d.source == "natives of the archive") & ~d.wrong].mean()), 2)
    for name, m in (("teachers, adults", (d.source == "teachers") & ~d.child), ("teachers, children", (d.source == "teachers") & d.child), ("voices", d.source == "voices")):
        r[name] = round(100 * share(alarm[m & d.wrong], np.ones((m & d.wrong).sum())), 2)
    for name, m in (("fine, adults", (d.source == "teachers") & ~d.child), ("fine, children", (d.source == "teachers") & d.child), ("fine, natives", d.source == "natives"), ("fine, voices", d.source == "voices")):
        r[name] = round(100 * share(alarm[m & ~d.wrong], d.weight[m & ~d.wrong]), 3)
    r["both"] = round((100 * share(alarm[(d.source == "teachers") & d.wrong], np.ones(((d.source == "teachers") & d.wrong).sum())) + r["voices"]) / 2, 2)
    return r


def try_(out, names, folders):
    d = Data(folders)
    turn, res = d.turns(), {}
    res["today, by heart"], res["today"] = {"seeds": [tell(d, d.alarm)]}, {"seeds": [tell(d, d.today)]}
    for name in names.split(","):
        t0 = time.time()
        seeds = []
        for seed in range(SEEDS):
            z = in_turns(d, name, seed, turn)
            seeds.append({**tell(d, fair(d, z, d.today, turn, d.over > 0 if made(name)[4] else None)), "agrees with teachers": round(float(np.corrcoef(z[d.source == "teachers"], d.target[d.source == "teachers"])[0, 1]), 4)})
        res[name] = {"numbers": sum(p.numel() for p in head(len(made(name)[0]), made(name)[2]).parameters()), "seeds": seeds}
        print(f"{name:22s} {time.time() - t0:5.0f} s", seeds, flush=True)
        json.dump(res, open(out, "w"), indent=1)


def board(out, files):
    res = {}
    for f in files:
        res.update(json.load(open(f)))
    keys = ["both", "teachers, adults", "teachers, children", "voices", "fine, adults", "fine, children", "fine, natives", "fine, voices"]
    print(f"{'trial':22s} {'numbers':>8s} | " + " | ".join(f"{k:>18s}" for k in keys))
    for name, r in sorted(res.items(), key=lambda t: -np.mean([s["both"] for s in t[1]["seeds"]])):
        cells = []
        for k in keys:
            v = [s[k] for s in r["seeds"]]
            cells.append(f"{np.mean(v):6.2f} ({min(v):5.2f}-{max(v):5.2f})" if len(v) > 1 else f"{v[0]:6.2f}              ")
        print(f"{name:22s} {r.get('numbers', 0):8d} | " + " | ".join(cells))
    json.dump(res, open(out, "w"), indent=1)


def best(path):
    """The rule of the head of this file: most found, and the smaller one when it is no more than a point behind."""
    res = {k: (float(np.mean([s["both"] for s in r["seeds"]])), r["numbers"]) for k, r in json.load(open(path)).items() if not k.startswith("today")}
    top = max(v for v, _ in res.values())
    return min((n, -v, k) for k, (v, n) in res.items() if v > top - 1)[2]


# ---------------------------------------------------------------------------------- family by family

def anew(d, turn):
    """The judge of today with its limits set anew: for each family the limit of the marks and that of the habits move together, at the same price."""
    a, b = d.normal - d.mark, d.over  # both above zero where there is an alarm today
    out = np.zeros(d.n, bool)
    steps_a, steps_b = np.r_[-np.inf, np.linspace(-.6, .5, 23)], np.r_[-np.inf, np.linspace(-4, 3, 29)]
    for k in range(FOLDS):
        use, mine = turn != k, turn == k
        for f in d.families:
            for young, g in groups(d):
                here = g & (d.family == f)
                if not (here & mine).any():
                    continue
                m = use & here
                bad = m & d.wrong
                fine = [(m & ~d.wrong & (d.source == s), least) for s, least in PRICES]
                fine = [(i, max(least, share(d.today[i], d.weight[i]))) for i, least in fine if i.any()]
                best = None
                for x in steps_a:
                    for y in steps_b:
                        told = lambda i: (a[i] > -x) | (b[i] > -y)  # noqa: B023, E731
                        if any(share(told(i), d.weight[i]) > price + 1e-9 for i, price in fine):
                            continue
                        t, v = bad & (d.source == "teachers"), bad & (d.source == "voices")
                        found = np.mean([told(i).mean() for i in (t, v) if i.any()] or [0])
                        if best is None or found > best[0]:
                            best = found, x, y
                if best:
                    i = here & mine
                    out[i] = (a[i] > -best[1]) | (b[i] > -best[2])
    return out


def draw(d, who, rng, n=2000):
    people, back = np.unique(who, return_inverse=True)
    return back, rng.multinomial(len(people), np.full(len(people), 1 / len(people)), n)


def lead(d, new, old, m):
    """How many more of the wrong sounds [m] the new alarms find, in points, and each draw of other people."""
    if not m.any():
        return None, None
    back, w = draw(d, d.who[m], np.random.default_rng(5))
    g = np.bincount(back, (new[m].astype(float) - old[m]), w.shape[1])
    n = np.bincount(back, minlength=w.shape[1])
    return 100 * float(g.sum() / n.sum()), 100 * (w @ g) / np.maximum(w @ n, 1)


def quant(v):
    return [round(float(x), 1) for x in np.quantile(v, (.025, .975))]


def verdict(d, f, seeds, base):
    """The rule of the head of this file. [seeds]: the alarms of each seed."""
    mean, parts = np.mean(seeds, 0), {}
    draws, points = [], []
    for name, s in (("teachers", d.source == "teachers"), ("voices", d.source == "voices"), ("phoneticians", d.source == "phoneticians")):
        m = s & (d.family == f) & d.wrong
        n = int(m.sum())
        point, w = lead(d, mean, base, m)
        parts[name] = {"wrong": n, "found today %": None if not n else round(100 * base[m].mean(), 1), "found %": None if not n else round(100 * float(mean[m].mean()), 1), "more, points": None if not n else [round(point, 1), *quant(w)]}
        if n >= 20 and name != "phoneticians":  # the archive is told apart: it had no say in what goes on
            draws.append(w)
            points.append([100 * float(s_[m].mean() - base[m].mean()) for s_ in seeds])
    if not draws:
        return {**parts, "goes on": False, "why": "fewer than 20 wrong sounds"}
    both = np.mean(draws, 0)
    low, high = quant(both)
    each = np.mean(points, 0)
    worse = [np.quantile(w, .975) < 0 for w in draws]
    ok = low > 0 and min(each) > 0 and not any(worse)
    return {**parts, "together, points": [round(float(np.mean(points)), 1), low, high], "each seed": [round(float(e), 1) for e in each], "goes on": bool(ok), "why": "" if ok else "worse for one truth" if any(worse) else "the interval holds zero" if low <= 0 else "not with every seed"}


def silence(d, z, lim_of, m):
    """Precision against coverage: the nearer a mark is to its limit, the sooner the head says nothing. A wrong sound without an answer was not found."""
    gap = np.abs(z - lim_of)
    rows = []
    for cover in (1.0, .95, .9, .8, .7, .5):
        told = gap >= np.quantile(gap[m], 1 - cover)
        alarm = m & told & (z < lim_of)
        w = d.weight
        tp, fp = w[alarm & d.wrong].sum(), w[alarm & ~d.wrong].sum()
        rows.append({"coverage %": round(100 * cover), "precision %": round(100 * tp / max(tp + fp, 1e-9), 1), "found %": round(100 * (alarm & d.wrong).sum() / max((m & d.wrong).sum(), 1), 1), "false alarms %": round(100 * fp / max(w[m & ~d.wrong].sum(), 1e-9), 2)})
    return rows


def families(out, trial, folders):
    d = Data(folders)
    turn = d.turns()
    base = d.today
    habit = d.over > 0 if made(trial)[4] else None
    marks = [in_turns(d, trial, s, turn) for s in range(SEEDS)]
    new = [fair(d, z, base, turn, habit) for z in marks]
    old = anew(d, turn)
    res = {"trial": trial, "today, knowing the learners": tell(d, d.alarm.astype(bool)), "today": tell(d, base), "limits set anew": tell(d, old), "head, each seed": [tell(d, a) for a in new], "families": {}}
    ens = np.mean(marks, 0)
    together = fair(d, ens, base, turn, habit)
    res["three heads together"] = tell(d, together)
    print("today, by heart   ", res["today, knowing the learners"])
    print("today             ", res["today"])
    print("limits set anew   ", res["limits set anew"])
    for r in res["head, each seed"]:
        print("head              ", r)
    print("three heads as one", res["three heads together"])
    for f in d.families:
        r = {"found by heart %": round(100 * share(d.alarm[(d.family == f) & d.wrong & (d.source == "teachers")], np.ones(((d.family == f) & d.wrong & (d.source == "teachers")).sum())), 1), "head": verdict(d, f, [a.astype(float) for a in new], base), "limits set anew": verdict(d, f, [old.astype(float)] * SEEDS, base)}
        fine = lambda a, s: round(100 * share(a[(d.family == f) & ~d.wrong & s], d.weight[(d.family == f) & ~d.wrong & s]), 2)  # noqa: B023, E731
        r["false alarms %"] = {n: {"today": fine(base, s), "anew": fine(old, s), "head": round(float(np.mean([fine(a, s) for a in new])), 2)} for n, s in (("learners", d.source == "teachers"), ("natives", d.source == "natives"), ("voices", d.source == "voices"))}
        res["families"][f] = r
        h, l = r["head"], r["limits set anew"]
        print(f"{f:16s} teachers {h['teachers']['wrong']:4d}: {h['teachers']['found today %']} -> anew {l['teachers']['found %']}, head {h['teachers']['found %']} | voices {h['voices']['wrong']:4d}: {h['voices']['found today %']} -> anew {l['voices']['found %']}, head {h['voices']['found %']} | "
              f"together {h.get('together, points')} seeds {h.get('each seed')} | false {r['false alarms %']} | {'GOES ON' if h['goes on'] else 'stays: ' + h['why']}{' (limits alone: ' + ('would go on' if l['goes on'] else l['why']) + ')'}", flush=True)
    # Precision against coverage, learners with teachers, for today's marks and for the head.
    t = np.empty(d.n)
    lim = limits(d, ens, base, np.ones(d.n, bool), habit)
    for f in d.families:
        for young, g in groups(d):
            t[g & (d.family == f)] = lim[f, young]
    for name, m in (("adults", (d.source == "teachers") & ~d.child), ("children", (d.source == "teachers") & d.child), ("voices", d.source == "voices")):
        # Today's judge says how sure it is by the larger of two leads: of the mark over its limit, and of a habit over its own.
        s = -np.maximum((d.normal - d.mark) / .3, d.over)
        res.setdefault("precision against coverage", {})[name] = {"today": silence(d, s, np.zeros(d.n), m), "head": silence(d, ens, np.where(np.isfinite(t), t, -9), m) if habit is None else silence(d, -np.maximum((np.where(np.isfinite(t), t, -9) - ens) / .3, d.over), np.zeros(d.n), m)}
        for k, v in res["precision against coverage"][name].items():
            print(f"{name:9s} {k:6s}", " | ".join(f"{r['coverage %']}%: precision {r['precision %']}, found {r['found %']}, false {r['false alarms %']}" for r in v))
    res["goes on"] = [f for f, r in res["families"].items() if r["head"]["goes on"]]
    json.dump(res, open(out, "w"), indent=1)
    print("go on to the exam:", res["goes on"])


# ---------------------------------------------------------------------------------- for the app

def teach(out, trial, chosen, folders):
    """One head of three seeds, taught with all who may teach, with limits set in turns; only the families that went on get one."""
    import onnx
    import torch
    d = Data(folders)
    layers, around, signs, _, beside = made(trial)
    habit = d.over > 0 if beside else None
    turn, base = d.turns(), d.today
    ens = np.mean([in_turns(d, trial, s, turn) for s in range(SEEDS)], 0)
    lim = limits(d, ens, base, np.ones(d.n, bool), habit)
    X = d.inner(layers, around) if layers else None
    nets = [learn(d, X, trial, np.arange(d.n), s) for s in range(SEEDS)]

    class Three(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.nets = torch.nn.ModuleList(nets)

        def forward(self, inner, signs, phone):
            return torch.stack([n(inner, signs, phone) for n in self.nets]).mean(0)
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "inner.onnx")
    k = np.arange(5)
    given = (torch.from_numpy(X[k]) if layers else torch.zeros(5, WIDTH), torch.from_numpy(d.signs[k]), torch.from_numpy(d.phone[k].astype(np.int64)))
    torch.onnx.export(Three().eval(), given, path, input_names=["inner", "signs", "phone"], output_names=["mark"], dynamic_axes={n: {0: "n"} for n in ("inner", "signs", "phone", "mark")}, opset_version=17, dynamo=False)
    m = onnx.load(path)
    assert not any(t.data_location == onnx.TensorProto.EXTERNAL for t in m.graph.initializer)
    go = json.load(open(chosen))["goes on"]
    rule = {"version": 1, "trial": trial, "layers": layers, "reach": 4 if around else 0, "beside habits": beside, "families": {f: {"adult": round(lim[f, False], 4), "child": round(lim[f, True], 4)} for f in d.families if np.isfinite(lim[f, False]) and np.isfinite(lim[f, True])}, "goes on": go}
    json.dump(rule, open(os.path.join(out, "inner.json"), "w"), indent=1)
    import onnxruntime as ort
    s = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    i = np.random.default_rng(1).choice(d.n, 3000)
    z = s.run(None, {"inner": X[i], "signs": d.signs[i], "phone": d.phone[i].astype(np.int64)})[0]
    print("exported", os.path.getsize(path), "bytes, largest difference", float(np.abs(z - np.mean([ask(n, d, X, i) for n in nets], 0)).max()))
    print(json.dumps(rule))


# ---------------------------------------------------------------------------------- the third round

# Today's own recipe (calibrate.py): one small network, taught by the learners alone, one limit for adults and one for children, the habits beside it. All
# that is new is what some layers hear, pressed into a few numbers and set next to the signs. "signs" is the control: nothing new at all.
RECIPE = {"signs": [], **{f"{l} pressed": [l] for l in LAYERS}, **{"-".join(map(str, v)) + " pressed": v for v in ([4, 8], [6, 12], [6, 18], [8, 15], [6, 12, 18])}}
NARROW = 64


def pressed(d, layers):
    """The main directions in which the states of each layer differ from sound to sound. Nobody has to say which sounds were right for that."""
    out, maps = [], []
    for l in layers:
        X = d.inner([l], False)
        mid = X.mean(0)
        some = np.random.default_rng(2).choice(d.n, min(d.n, 40000), replace=False)
        w, v = np.linalg.eigh(np.cov((X[some] - mid).T.astype(np.float64)))
        v = (v[:, ::-1][:, :NARROW] / np.sqrt(w[::-1][:NARROW])).astype(np.float32)
        out.append((X - mid) @ v)
        maps.append((mid, v))
    return out, maps


def by_recipe(d, layers, seed, turn, given=None):
    """The mark of every sound: learners by the four fifths of the learners that do not hold them, natives and voices by the mean of all five."""
    from calibrate import fit
    Q = np.concatenate([d.signs, *(given if given is not None else pressed(d, layers)[0])], 1)
    t = np.flatnonzero(d.source == "teachers")
    w = np.where(d.target[t] < J.WRONG, 3.0, np.where(d.target[t] < J.OFF, 2.0, 1.0))
    unseen, predict, weights = fit(Q[t], d.target[t].astype(np.float32), w, (turn[t] + seed) % FOLDS, 32)  # the groups stay, and each begins somewhere else
    z = np.clip(np.concatenate([predict(Q[a:a + 20000]) for a in range(0, d.n, 20000)]), 0, 2)
    z[t] = np.clip(unseen, 0, 2)
    return z, weights


def two_limits(d, z, use):
    """As today, one limit for adults and one for children, at the price of today: among all fine sounds of learners, of natives and of voices, each by itself."""
    habit, out = d.over > 0, {}
    for young, g in groups(d):
        m = use & g & ~d.wrong
        each = [(m & (d.source == s), least) for s, least in PRICES]
        out[young] = min(limit_for(z[i], d.weight[i], max(least, share(d.today[i], d.weight[i])), habit[i]) for i, least in each if i.any())
    return out


def told(d, z, turn):
    out = np.zeros(d.n, bool)
    for k in range(FOLDS):
        lim = two_limits(d, z, turn != k)
        out[turn == k] = ((z < np.where(d.child, lim[True], lim[False])) | (d.over > 0))[turn == k]
    return out


def recipe(out, names, folders):
    d = Data(folders)
    turn, res = d.turns(), {"today": {"seeds": [tell(d, d.today)]}}
    for name in names.split(","):
        t0, seeds, layers = time.time(), [], RECIPE[name]
        given, _ = pressed(d, layers)
        for seed in range(SEEDS):
            z, w = by_recipe(d, layers, seed, turn, given)
            seeds.append({**tell(d, told(d, z, turn)), "agrees with teachers": round(float(np.corrcoef(z[d.source == "teachers"], d.target[d.source == "teachers"])[0, 1]), 4)})
        res[name] = {"numbers": sum(np.size(v) for v in w.values()) + len(layers) * WIDTH * (NARROW + 1), "seeds": seeds}
        print(f"{name:22s} {time.time() - t0:5.0f} s", seeds, flush=True)
        json.dump(res, open(out, "w"), indent=1)


def dearer(d, f, seeds, base, of=tuple(s for s, _ in PRICES)):
    """The truth in which a family costs clearly more false alarms than today; None when it does so in none."""
    mean = np.mean(seeds, 0)
    for s in of:
        m = (d.family == f) & ~d.wrong & (d.source == s)
        if m.any():
            back, w = draw(d, d.who[m], np.random.default_rng(6))
            g, n = np.bincount(back, (mean[m] - base[m]) * d.weight[m], w.shape[1]), np.bincount(back, d.weight[m], w.shape[1])
            if np.quantile((w @ g) / np.maximum(w @ n, 1e-9), .025) > 0:
                return s
    return None


def recipe_families(out, name, folders):
    d = Data(folders)
    turn, base, layers = d.turns(), d.today, RECIPE[name]
    given, _ = pressed(d, layers)
    marks = [by_recipe(d, layers, s, turn, given)[0] for s in range(SEEDS)]
    plain = [by_recipe(d, [], s, turn, [])[0] for s in range(SEEDS)]
    new, control = [told(d, z, turn) for z in marks], [told(d, z, turn) for z in plain]
    res = {"trial": name, "today": tell(d, base), "control, each seed": [tell(d, a) for a in control], "with the layers, each seed": [tell(d, a) for a in new], "families": {}}
    for k in ("today", "control, each seed", "with the layers, each seed"):
        for r in res[k] if isinstance(res[k], list) else [res[k]]:
            print(f"{k:28s}", r)
    for f in d.families:
        v = verdict(d, f, [a.astype(float) for a in new], base)
        cost = dearer(d, f, [a.astype(float) for a in new], base)
        if v["goes on"] and cost:
            v["goes on"], v["why"] = False, f"clearly more false alarms among {cost}"
        c = verdict(d, f, [a.astype(float) for a in control], base)
        fine = lambda a, m: round(100 * share(a[(d.family == f) & ~d.wrong & m], d.weight[(d.family == f) & ~d.wrong & m]), 2)  # noqa: B023, E731
        price = {n: {"today": fine(base, m), "control": round(float(np.mean([fine(a, m) for a in control])), 2), "head": round(float(np.mean([fine(a, m) for a in new])), 2)}
                 for n, m in (("learners", d.source == "teachers"), ("natives", d.source == "natives"), ("voices", d.source == "voices"))}
        res["families"][f] = {"head": v, "control": c, "false alarms %": price}
        print(f"{f:16s} teachers {v['teachers']['wrong']:4d}: {v['teachers']['found today %']} -> control {c['teachers']['found %']}, layers {v['teachers']['found %']} | voices {v['voices']['wrong']:4d}: {v['voices']['found today %']} -> control "
              f"{c['voices']['found %']}, layers {v['voices']['found %']} | together {v.get('together, points')} seeds {v.get('each seed')} | false {price} | {'GOES ON' if v['goes on'] else 'stays: ' + v['why']}", flush=True)
    ens, lead_ = np.mean(marks, 0), lambda z, lim: -np.maximum((np.where(d.child, lim[True], lim[False]) - z) / .3, d.over)
    everybody = np.ones(d.n, bool)
    for who, m in (("adults", (d.source == "teachers") & ~d.child), ("children", (d.source == "teachers") & d.child), ("voices", d.source == "voices")):
        curves = {"today": silence(d, -np.maximum((d.normal - d.mark) / .3, d.over), np.zeros(d.n), m), "head": silence(d, lead_(ens, two_limits(d, ens, everybody)), np.zeros(d.n), m)}
        res.setdefault("precision against coverage", {})[who] = curves
        for k, v in curves.items():
            print(f"{who:9s} {k:6s}", " | ".join(f"{r['coverage %']}%: precision {r['precision %']}, found {r['found %']}, false {r['false alarms %']}" for r in v))
    res["goes on"] = [f for f, r in res["families"].items() if r["head"]["goes on"]]
    json.dump(res, open(out, "w"), indent=1)
    print("go on to the exam:", res["goes on"])


def recipe_teach(out, name, chosen, folders):
    """The network for the app: three seeds of five in one graph, with the limits of all who may teach."""
    import onnx
    import onnxruntime as ort
    import torch
    d = Data(folders)
    turn, layers = d.turns(), RECIPE[name]
    given, maps = pressed(d, layers)
    made_ = [by_recipe(d, layers, s, turn, given) for s in range(SEEDS)]
    lim = two_limits(d, np.mean([z for z, _ in made_], 0), np.ones(d.n, bool))

    class Marks(torch.nn.Module):
        def __init__(self):
            super().__init__()
            for j, (mid, v) in enumerate(maps):
                self.register_buffer(f"mid{j}", torch.from_numpy(mid))
                self.register_buffer(f"way{j}", torch.from_numpy(v))
            for j, (_, w) in enumerate(made_):
                for k in ("mean", "scale", "w1", "b1", "w2"):
                    self.register_buffer(f"{k}{j}", torch.from_numpy(np.asarray(w[k], np.float32)))
            self.b2 = [float(w["b2"]) for _, w in made_]

        def forward(self, inner, signs, phone):
            q = torch.cat([signs] + [(inner[:, j * WIDTH:(j + 1) * WIDTH] - getattr(self, f"mid{j}")) @ getattr(self, f"way{j}") for j in range(len(maps))], 1)
            z = [torch.relu(((q - getattr(self, f"mean{j}")) * getattr(self, f"scale{j}")) @ getattr(self, f"w1{j}").T + getattr(self, f"b1{j}")) @ getattr(self, f"w2{j}") + self.b2[j] for j in range(len(made_))]
            return torch.stack([v.clamp(0, 2) for v in z]).mean(0) + 0 * phone.to(torch.float32)
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "inner.onnx")
    X = d.inner(layers, False)
    k = np.arange(5)
    f = (torch.from_numpy(X[k]), torch.from_numpy(d.signs[k]), torch.from_numpy(d.phone[k].astype(np.int64)))
    torch.onnx.export(Marks().eval(), f, path, input_names=["inner", "signs", "phone"], output_names=["mark"], dynamic_axes={n: {0: "n"} for n in ("inner", "signs", "phone", "mark")}, opset_version=17, dynamo=False)
    assert not any(t.data_location == onnx.TensorProto.EXTERNAL for t in onnx.load(path).graph.initializer)
    rule = {"version": 1, "trial": name, "layers": layers, "reach": 0, "beside habits": True, "families": {f: {"adult": round(lim[False], 4), "child": round(lim[True], 4)} for f in d.families}, "goes on": json.load(open(chosen))["goes on"]}
    json.dump(rule, open(os.path.join(out, "inner.json"), "w"), indent=1)
    i = np.random.default_rng(1).choice(d.n, 3000)
    z = ort.InferenceSession(path, providers=["CPUExecutionProvider"]).run(None, {"inner": X[i], "signs": d.signs[i], "phone": d.phone[i].astype(np.int64)})[0]
    m = d.source[i] != "teachers"  # the others were marked by the same mean of five
    print("exported", os.path.getsize(path), "bytes, largest difference", float(np.abs(z - np.mean([z_[i] for z_, _ in made_], 0))[m].max()))
    print(json.dumps(rule))


def exam(out, folder, folders):
    """Everything is fixed. One look, at people and sentences that taught nothing; the archive only here, where it can only speak against.

    A family passes that went on from the validation, finds more than today by the same rule (verdict), is not clearly worse among the Brazilians and
    costs clearly more false alarms nowhere: more found for more false alarms is another limit, not a better ear."""
    import onnxruntime as ort
    rule = json.load(open(os.path.join(folder, "inner.json")))
    s = ort.InferenceSession(os.path.join(folder, "inner.onnx"), providers=["CPUExecutionProvider"])
    d = Data(folders, clean=False)
    X = d.inner(rule["layers"], rule["reach"] > 0)
    z = np.concatenate([s.run(None, {"inner": X[a:a + 4096], "signs": d.signs[a:a + 4096], "phone": d.phone[a:a + 4096].astype(np.int64)})[0] for a in range(0, d.n, 4096)])
    base = d.today
    lim = {(f, y): rule["families"].get(f, {}).get("child" if y else "adult", -np.inf) for f in d.families for y in (False, True)}
    new = under(d, z, lim, d.over > 0 if rule.get("beside habits") else None)
    # What would happen with the head only where it won, and today's judge everywhere else.
    mixed = np.where(np.isin(d.family, rule["goes on"]), new, base)
    res = {"trial": rule["trial"], "today": tell(d, base), "head everywhere": tell(d, new), "head where it won": tell(d, mixed), "families": {}}
    for k in ("today", "head everywhere", "head where it won"):
        print(f"{k:18s}", res[k])
    for f in d.families:
        r = {"won in validation": f in rule["goes on"], "head": verdict(d, f, [new.astype(float)] * SEEDS, base)}
        v = r["head"]
        _, w = lead(d, new.astype(float), base, (d.source == "phoneticians") & (d.family == f) & d.wrong)
        dear = dearer(d, f, [new.astype(float)], base, ("teachers", "natives", "voices", "phoneticians", "natives of the archive"))
        r["why not"] = ("did not go on from the validation" if not r["won in validation"] else v["why"] if not v["goes on"] else "worse among the Brazilians" if w is not None and np.quantile(w, .975) < 0
                        else f"clearly more false alarms among {dear}" if dear else "")
        r["passes"] = not r["why not"]
        t = (d.family == f) & (d.source == "teachers")
        r["precision among learners %"] = {k: round(100 * float((a[t] & d.wrong[t]).sum() / a[t].sum()), 1) if a[t].any() else None for k, a in (("today", base), ("head", new))}
        fine = lambda a, m: round(100 * share(a[(d.family == f) & ~d.wrong & m], d.weight[(d.family == f) & ~d.wrong & m]), 2)  # noqa: B023, E731
        r["false alarms %"] = {n: {"today": fine(base, m), "head": fine(new, m)} for n, m in (("learners", d.source == "teachers"), ("Brazilians", d.source == "phoneticians"), ("natives", d.source == "natives"), ("natives of the archive", d.source == "natives of the archive"), ("voices", d.source == "voices"))}
        res["families"][f] = r
        h = r["head"]
        print(f"{'*' if r['won in validation'] else ' '} {f:16s} teachers {h['teachers']['wrong']:4d}: {h['teachers']['found today %']} -> {h['teachers']['found %']} | voices {h['voices']['wrong']:4d}: {h['voices']['found today %']} -> {h['voices']['found %']} | Brazilians {h['phoneticians']['wrong']:4d}: {h['phoneticians']['found today %']} -> {h['phoneticians']['found %']} | together {h.get('together, points')} | false {r['false alarms %']} | precision among learners {r['precision among learners %']} | {'PASSES' if r['passes'] else 'stays: ' + r['why not']}")
    res["passes"] = [f for f, r in res["families"].items() if r["passes"]]
    print("pass the exam:", res["passes"])
    json.dump(res, open(out, "w"), indent=1)


def cost(whole, opened, small):
    """Time and room on this machine, which is not a phone: what counts is the difference."""
    import resource

    import onnxruntime as ort

    def session(p, threads):
        o = ort.SessionOptions()
        o.intra_op_num_threads, o.inter_op_num_threads = threads, 1
        return ort.InferenceSession(p, o, providers=["CPUExecutionProvider"])
    rng = np.random.default_rng(1)
    nets = {"as it is": session(whole, 2), "with inner answers": session(opened, 2)}
    h = session(small, 2)
    wide = next(i.shape[1] for i in h.get_inputs() if i.name == "inner")
    # Two seconds twice: what is slow only at the beginning is a machine that is warming up, and no price of the head.
    for seconds in (2, 6, 12, 2):
        x = rng.normal(0, 1, (1, 16000 * seconds)).astype(np.float32)
        times = {k: [] for k in nets}
        for turn in range(16):
            for k in list(nets) if turn % 2 else list(nets)[::-1]:
                t = time.perf_counter()
                nets[k].run(None, {"audio": x})
                if turn > 2:
                    times[k].append(time.perf_counter() - t)
        n = 12 * seconds
        t = time.perf_counter()
        for _ in range(20):
            h.run(None, {"inner": rng.normal(0, 1, (n, wide)).astype(np.float32), "signs": np.zeros((n, SIGNS), np.float32), "phone": np.zeros(n, np.int64)})
        one = (time.perf_counter() - t) / 20
        a, b = (np.median(times[k]) * 1000 for k in nets)
        (a0, a1), (b0, b1) = (np.quantile(times[k], (.25, .75)) * 1000 for k in nets)
        print(f"{seconds:3d} s of speech: the network {a:.0f} ms as it is ({a0:.0f} to {a1:.0f}), {b:.0f} ms with inner answers ({b0:.0f} to {b1:.0f}; {100 * (b - a) / a:+.1f}%); the head {one * 1000:.1f} ms for {n} sounds")
    print("size of the head:", os.path.getsize(small), "bytes; most memory of this process:", resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024, "MB")


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "plan":
        print("\n".join(AGAIN if "again" in a else RECIPE if "recipe" in a else trials()))
    elif a[0] == "best":
        print(best(a[1]))
    else:
        {"open": open_, "thin": thin, "try": lambda o, n, *f: try_(o, n, list(f)), "board": lambda o, *f: board(o, f), "families": lambda o, t, *f: families(o, t, list(f)),
         "teach": lambda o, t, c, *f: teach(o, t, c, list(f)), "exam": lambda o, h, *f: exam(o, h, list(f)), "cost": cost,
         "recipe": lambda o, n, *f: recipe(o, n, list(f)), "recipe-families": lambda o, t, *f: recipe_families(o, t, list(f)), "recipe-teach": lambda o, t, c, *f: recipe_teach(o, t, c, list(f))}[a[0]](*a[1:])
