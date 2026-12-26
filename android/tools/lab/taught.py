"""Does the judge hear more of what Brazilians do, once the mistakes that phoneticians marked teach it?

usage: python taught.py readers  <folder> <out folder>                         of the readers of VCTK only those whose voice is kept for exams
       python taught.py try      <out.json> <trial,trial,...> <folders...>      trials, three seeds each, judged by people and sentences they never heard
       python taught.py board    <out.json> <try.json...>                       all of them next to each other, and the one to go on with
       python taught.py families <out.json> <trial> <folders...>                sound by sound: what goes on to the exam
       python taught.py teach    <out folder> <trial> <families.json> <folders...>    the network and its limits, taught by everybody who may
       python taught.py exam     <out.json> <folder of teach> <folders...>      once

A folder is one of inner.py: what the judge of the app said (heard.jsonl), the 131 signs it goes by, and what the seventh layer of its network heard over
every sound. That layer is pressed into 64 numbers, as in P1-04, and a small network of one hidden layer turns signs and layer into a mark.

Who teaches
  teachers  speechocean762, training half: Chinese learners, five marks for each sound (CC BY 4.0)
  marked    L2-ARCTIC and EpaDB: 74 learners of seven languages, every sound that phoneticians heard as another one (marked.py; CC BY-NC 4.0, not for sale)
  readers   29 natives of ten accents reading the news (VCTK, CC BY 4.0): only those whose synthetic voice may teach as well; everything they say is fine
  natives   LibriSpeech dev-clean: Americans, fine as well
  voices    synthetic, one sound changed the way Portuguese does it. They only say whether the limits hold; they do not teach the marks

The rules, written before the first trial
  1. Nobody is judged by a network that heard them, nor by one that heard the sentence from somebody else: among the marked everybody reads the same ones.
     What the archive reads teaches nobody.
  2. Same price. Today's judge is the one that was mended first, for the English that natives speak (accents.py, rule 5): nothing is won by its old faults.
     Within each difficulty the new judge may not raise more false alarms than today's: not among the fine sounds of the teachers' learners, not
     among those of the marked, not among readers, natives or voices, each by itself. For the last three one in a thousand is as few as can be counted.
  3. The best trial finds most, the mean of teachers, marked and voices. Between two that differ by less than one point the simpler one goes on.
  4. A difficulty goes on to the exam when the mean of the truths with 20 cases or more is above today's with an interval of 95% (drawing people) above zero
     and with each seed, when no truth is clearly worse and no price clearly higher.
  5. The exam is looked at once: the Speech Accent Archive, where nobody taught anything (33 Brazilians, 171 people of languages like ours, 1,026 others,
     natives of every accent), readers of VCTK who did not teach, and the halves of speechocean762, LibriSpeech and the voices that are kept for it.
  6. A difficulty passes when it went on, finds more among the Brazilians and the languages like ours taken together (interval above zero), and costs clearly
     more false alarms nowhere, no accent of natives with eight people or more excepted. Some twenty-five groups are looked at, and one of them would seem
     dearer by mere chance every other time: so the interval of each is widened for their number.

The second round (ROUND=2), thought of after the first one was read (51862403795). Nothing passed there. With the marked mistakes the judge finds more of what
phoneticians mark, 15 of 100 instead of 11, and less of what teachers mark: they forgive what phoneticians write down, and one network learns the middle of
both. So
  a. The network is told whose ruler it is asked for, -1 for the teachers and +1 for the phoneticians. What natives say is fine by either.
  b. What decides are the marked and the voices, whose slips are those of Portuguese and Spanish; the prices are those of the marked, of natives, readers and
     voices. The learners of the teachers are told apart: by the ruler of the phoneticians nobody has ever marked them.
  c. Children keep the judge of today: no phonetician has marked one.
  d. Rules 1, 3, 4, 5 and 6 stay as they are. The exam is still to be looked at for the first time.
"""
from __future__ import annotations

import collections
import json
import os
import re
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import accents as A  # noqa: E402
import inner as I  # noqa: E402
import judge as J  # noqa: E402
import rights as R  # noqa: E402

LAYER, FOLDS, SEEDS = 7, 5, 3
EPOCHS = int(os.environ.get("EPOCHS", 40))
ROUND = int(os.environ.get("ROUND", 1))
PRICES = (("teachers", 0.0), ("marked", 0.0), ("natives", I.RARE), ("readers", I.RARE), ("voices", I.RARE))
TRUTHS = ("teachers", "marked", "voices")
if ROUND == 2:
    PRICES, TRUTHS = PRICES[1:], TRUTHS[1:]
I.PRICES = PRICES
# name -> (who teaches, with the layer, each corpus counts the same, hidden units), the simplest first
TRIALS = {
    "teachers 7": (("teachers",), True, False, 32),  # the recipe of P1-04, which the app has switched off: the control
    "both": (("teachers", "marked"), False, False, 32),
    "both 7": (("teachers", "marked"), True, False, 32),
    "marked 7": (("marked",), True, False, 32),
    "both even 7": (("teachers", "marked"), True, True, 32),
    "all even 7": (("teachers", "marked", "readers", "natives"), True, True, 32),
    "both even 7 wide": (("teachers", "marked"), True, True, 96),
    "all even 7 wide": (("teachers", "marked", "readers", "natives"), True, True, 96),
}
if ROUND == 2:  # whoever teaches is asked by a ruler of their own
    ALL = ("teachers", "marked", "readers", "natives")
    TRIALS = {"asked 7": (ALL, True, True, 32), "asked 7 wide": (ALL, True, True, 96), "asked 7 full": (ALL, "full", True, 128),
              "asked 7 wide and voices": ((*ALL, "voices"), True, True, 96), "asked 7 full and voices": ((*ALL, "voices"), "full", True, 128)}
MODES = ("one", "kin", "free")[ROUND - 1:]


def ruler(d, teaching=None):
    """Whose ruler each sound is asked by; natives, who are fine by both, teach now one and now the other."""
    r = np.where(d.source == "teachers", -1.0, 1.0)
    if teaching is not None:
        both = np.isin(d.source, ("natives", "readers"))
        r[both] = np.random.default_rng(teaching).choice((-1.0, 1.0), both.sum())
    return r.astype(np.float32)


# ---------------------------------------------------------------------------------- who stands where

def readers(folder, out):
    """A reader teaches only if their synthetic voice does (accents.py teach), and sits the exam only if that voice is kept for it: the others stay out."""
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(folder, "list.jsonl"), encoding="utf8") as f:
        rows = [r for r in map(json.loads, f) if A.half(r["who"]) == "exam"]
    ids = {r["id"] for r in rows}
    with open(os.path.join(out, "list.jsonl"), "w", encoding="utf8") as f:
        f.writelines(json.dumps({**r, "part": "exam"}) + "\n" for r in rows)
    with open(os.path.join(folder, "heard.jsonl"), encoding="utf8") as f, open(os.path.join(out, "heard.jsonl"), "w", encoding="utf8") as g:
        g.writelines(l for l in f if json.loads(l)["id"] in ids)
    # The numbers stay where they are: the rows know their place in the file.
    for name in ("signs.f32", "inner.f16", "layers.json"):
        if not os.path.exists(os.path.join(out, name)):
            os.link(os.path.join(folder, name), os.path.join(out, name))
    print(len({r["who"] for r in rows}), "readers,", len(rows), "sentences")


class Heard:
    """Everybody who may teach, with today's verdicts, the groups that take turns, and who can be judged fairly."""

    def __init__(self, folders):
        self.d = d = I.Data(folders)
        self.turn = d.turns()
        rng = np.random.default_rng(12)
        self.sentence = np.full(d.n, -1)
        said = collections.defaultdict(set)
        for t, w in zip(d.sentence, d.who):
            said[t].add(w)
        same = np.isin(d.source, ("marked", "readers")) & np.array([len(said[t]) > 1 for t in d.sentence])
        for i, t in enumerate(rng.permutation(np.unique(d.sentence[same]))):
            self.sentence[same & (d.sentence == t)] = i % FOLDS
        self.judged = ~same | (self.turn == self.sentence)
        self.layer = I.pressed(d, [LAYER])
        self.weight = np.where(d.target < J.WRONG, 3.0, np.where(d.target < J.OFF, 2.0, 1.0))

    def teaches(self, k, who):
        """The sounds that teach the network which judges group [k]."""
        d = self.d
        m = np.isin(d.source, who) & (self.turn != k) & (self.sentence != k)
        assert not {*d.who[m]} & {*d.who[self.judged & (self.turn == k) & np.isin(d.source, who)]}, "somebody is on both sides"
        return np.flatnonzero(m)


# ---------------------------------------------------------------------------------- the network of the marks

def learn(Q, y, w, who, use, hidden, seed):
    """One hidden layer. It stops when an eighth of the people who teach, kept aside, are marked no better."""
    import torch
    torch.manual_seed(seed)
    rng = np.random.default_rng(seed)
    people = rng.permutation(np.unique(who[use]))
    aside = np.isin(who[use], people[:max(1, len(people) // 8)])
    tr, va = use[~aside], use[aside]
    mu, sd = Q[tr].mean(0), Q[tr].std(0) + 1e-3
    Z = lambda i: torch.from_numpy(((Q[i] - mu) / sd).astype(np.float32))  # noqa: E731
    Y, W = torch.from_numpy(y.astype(np.float32)), torch.from_numpy((w / w[tr].mean()).astype(np.float32))
    net = torch.nn.Sequential(torch.nn.Linear(Q.shape[1], hidden), torch.nn.ReLU(), torch.nn.Dropout(.1), torch.nn.Linear(hidden, 1))
    with torch.no_grad():
        net[3].bias.fill_(float(np.average(y[tr], weights=w[tr])))
    opt = torch.optim.AdamW(net.parameters(), 2e-3, weight_decay=1e-3)
    T, V = Z(tr), Z(va)
    best, kept, bad = np.inf, None, 0
    for _ in range(EPOCHS):
        net.train()
        for i in np.array_split(rng.permutation(len(tr)), max(12, len(tr) // 1024)):
            loss = (W[tr[i]] * (net(T[i])[:, 0] - Y[tr[i]]) ** 2).mean()
            opt.zero_grad()
            loss.backward()
            opt.step()
        net.eval()
        with torch.no_grad():
            v = float((W[va] * (net(V)[:, 0] - Y[va]) ** 2).mean())
        if v < best - 1e-5:
            best, bad, kept = v, 0, {k: p.clone().numpy() for k, p in net.state_dict().items()}
        else:
            bad += 1
            if bad >= 6:
                break
    return {"mean": mu, "scale": 1 / sd, "w1": kept["0.weight"], "b1": kept["0.bias"], "w2": kept["3.weight"][0], "b2": float(kept["3.bias"][0])}


def ask(net, Q):
    out = [np.maximum(((Q[a:a + 20000] - net["mean"]) * net["scale"]) @ net["w1"].T + net["b1"], 0) @ net["w2"] + net["b2"] for a in range(0, len(Q), 20000)]
    return np.clip(np.concatenate(out), 0, 2).astype(np.float32)


def balance(h, use, even):
    """What each sound weighs: a wrong one three times a fine one, as in calibrate.py; and each corpus the same in all, when [even]."""
    w = h.weight.copy()
    if even:
        for s in set(h.d.source[use]):
            m = use[h.d.source[use] == s]
            w[h.d.source == s] /= w[m].sum()
        w *= len(use)
    return w


def marks(h, trial, seed):
    """The mark of every sound: by the network that heard neither the person nor the sentence, or by the mean of all five where nobody taught."""
    who, layer, even, hidden = TRIALS[trial]
    d = h.d
    Q = np.concatenate([d.signs, *([d.inner([LAYER], False)] if layer == "full" else h.layer[0] if layer else []), *([ruler(d)[:, None]] if ROUND == 2 else [])], 1)
    nets, z = [], np.zeros(d.n, np.float32)
    for k in range(FOLDS):
        use = h.teaches(k, who)
        if ROUND == 2:
            Q[:, -1] = ruler(d, 10 * seed + k)
        nets.append(learn(Q, d.target, balance(h, use, even), d.who, use, hidden, 10 * seed + k))
        if ROUND == 2:
            Q[:, -1] = ruler(d)
        mine = np.flatnonzero(np.isin(d.source, who) & (h.turn == k))
        z[mine] = ask(nets[-1], Q[mine])
    rest = np.flatnonzero(~np.isin(d.source, who))
    if len(rest):
        z[rest] = np.mean([ask(n, Q[rest]) for n in nets], 0)
    return z, nets


# ---------------------------------------------------------------------------------- limits

def price_of(d, use, here, factor):
    """What today's judge pays in this difficulty, for each kind of fine sounds."""
    out = []
    for s, least in PRICES:
        m = use & here & ~d.wrong & (d.source == s)
        if m.any():
            out.append((m, max(least, factor * I.share(d.today[m], d.weight[m]))))
    return out


def free_limits(d, z, use, here, factor):
    """The limit of the marks and that of the habits of Brazilians together: the pair that finds most at the price of today."""
    fine = price_of(d, use, here, factor)
    bad = [use & here & d.wrong & (d.source == s) for s in TRUTHS]
    bad = [m for m in bad if m.sum() >= 5]
    if not fine or not bad:
        return -np.inf, np.inf if not fine else 0.0
    some = np.concatenate([z[m] for m in bad])
    xs = np.r_[-np.inf, np.unique(np.quantile(some, np.linspace(.02, .9, 36)))]
    ys = np.r_[np.inf, np.linspace(4, -4, 33)]
    best = (-1.0, -np.inf, np.inf)
    F = [(z[m], d.over[m], d.weight[m] / d.weight[m].sum(), p) for m, p in fine]
    B = [(z[m], d.over[m]) for m in bad]
    for y in ys:
        # For each limit of the habits the highest limit of the marks that the price allows.
        most = np.inf
        for zz, oo, ww, p in F:
            habit = oo > y
            left = p - ww[habit].sum()
            if left < -1e-12:
                most = None
                break
            rest = np.argsort(zz[~habit])
            c = np.cumsum(ww[~habit][rest])
            n = int(np.searchsorted(c, left + 1e-12, side="right"))
            most = min(most, float(zz[~habit][rest][n]) if n < len(rest) else np.inf)
        if most is None:
            break  # a lower limit of the habits costs even more
        x = max((v for v in xs if v <= most), default=-np.inf)
        found = float(np.mean([((zz < x) | (oo > y)).mean() for zz, oo in B]))
        if found > best[0] + 1e-9:
            best = (found, x, y)
    return best[1], best[2]


def limits(d, z, use, mode, factor=1.0):
    """(difficulty, child) -> limit of the marks and of the habits. "one" for everything, one for each "kin" of sounds, or both limits "free"."""
    out = {}
    if mode == "one":
        for young, g in I.groups(d):
            each = price_of(d, use, g, factor)
            x = min((I.limit_for(z[m], d.weight[m], p, d.over[m] > 0) for m, p in each), default=-np.inf)
            out.update({(f, young): (x, 0.0) for f in d.families})
        return out
    for f in d.families:
        for young, g in I.groups(d):
            here = g & (d.family == f)
            if mode == "free":
                out[f, young] = free_limits(d, z, use, here, factor)
            else:
                each = price_of(d, use, here, factor)
                out[f, young] = (min((I.limit_for(z[m], d.weight[m], p, d.over[m] > 0) for m, p in each), default=-np.inf), 0.0)
    return out


def told(d, z, lim, which=None):
    x, y = np.empty(d.n), np.empty(d.n)
    for (f, young), (a, b) in lim.items():
        m = (d.child == young) & (d.family == f)
        x[m], y[m] = a, b
    return (z < x) | (d.over > y)


def fair(h, z, mode, factor=1.0):
    """The alarms of a mark, each person with limits that were set by others."""
    d, out = h.d, np.zeros(h.d.n, bool)
    for k in range(FOLDS):
        mine = h.turn == k
        out[mine] = told(d, z, limits(d, z, h.judged & ~mine, mode, factor))[mine]
    return out


# ---------------------------------------------------------------------------------- counting

def impacts():
    s = open(os.path.join(HERE, "..", "..", "core", "src", "main", "kotlin", "app", "lingo", "core", "learning", "Skill.kt"), encoding="utf8").read()
    out = {}
    for m in re.finditer(r'\n        sound\("([a-z_]+)", (.*?)\),(?=\n)', s, re.S):
        n = re.findall(r", ([01]\.\d+)(?=[,)]|$)", m.group(2))
        out["snd." + m.group(1)] = float(n[0]) if n else 1.0
    return out


def tell(d, alarm, judged):
    r = {}
    pc = lambda m: round(100 * I.share(alarm[m], d.weight[m]), 3) if m.any() else None  # noqa: E731
    for name, m in (("teachers", d.source == "teachers"), ("marked", d.source == "marked"), ("voices", d.source == "voices")):
        r["found, " + name] = pc(judged & m & d.wrong)
    for s, _ in PRICES:
        r["false, " + s] = pc(judged & (d.source == s) & ~d.wrong)
    r["found, mean"] = round(float(np.mean([r["found, " + s] for s in TRUTHS if r["found, " + s] is not None])), 2)
    imp = impacts()
    w = np.array([imp.get(f, 1.0) for f in d.family])
    m = judged & d.wrong & np.isin(d.source, ("teachers", "marked"))
    r["found, by what it costs the listener"] = round(100 * float((w[m] * alarm[m]).sum() / max(w[m].sum(), 1e-9)), 2)
    return r


def try_(out, names, folders):
    h = Heard(folders)
    d = h.d
    print("not for sale:", R.not_for_sale(R.permitted(folders, clean=True)[0]), flush=True)
    res = {"today": {"seeds": [tell(d, d.today, h.judged)]}}
    print("today", res["today"]["seeds"][0], flush=True)
    for name in names.split(","):
        t0, seeds = time.time(), collections.defaultdict(list)
        for seed in range(SEEDS):
            z, _ = marks(h, name, seed)
            for mode in MODES:
                seeds[f"{name}, {mode}"].append(tell(d, fair(h, z, mode), h.judged))
            seeds[f"{name}, free, half the price"].append(tell(d, fair(h, z, "free", .5), h.judged))
        for k, v in seeds.items():
            res[k] = {"numbers": (131 + (I.WIDTH if TRIALS[name][1] == "full" else I.NARROW if TRIALS[name][1] else 0) + ROUND + 1) * TRIALS[name][3], "seeds": v}
            print(f"{k:34s}", {q: round(float(np.mean([s[q] for s in v])), 2) for q in v[0]}, flush=True)
        print(f"{name}: {time.time() - t0:.0f} s", flush=True)
        json.dump(res, open(out, "w"), indent=1)


def board(out, files):
    res = {}
    for f in files:
        res.update(json.load(open(f)))
    keys = ["found, mean", "found, teachers", "found, marked", "found, voices", "found, by what it costs the listener", "false, teachers", "false, marked", "false, natives", "false, readers", "false, voices"]
    keys = [k for k in keys if all(k in s for r in res.values() for s in r["seeds"])]
    print(f"{'':36s}" + "".join(f"{k.replace('found, by what it costs the listener', 'by cost')[-16:]:>18s}" for k in keys))
    for name, r in sorted(res.items(), key=lambda t: -np.mean([s["found, mean"] for s in t[1]["seeds"]])):
        print(f"{name:36s}" + "".join(f"{np.mean([s[k] for s in r['seeds']]):18.2f}" for k in keys))
    order = [f"{t}, {m}" for m in MODES for t in TRIALS]
    full = {k: float(np.mean([s["found, mean"] for s in res[k]["seeds"]])) for k in order if k in res}
    top = max(full.values())
    best = next(k for k in order if k in full and full[k] > top - 1)
    json.dump({"best": best, "all": res}, open(out, "w"), indent=1)
    print("going on with:", best)


def families(out, trial, folders):
    h = Heard(folders)
    d = h.d
    name, mode = trial.rsplit(", ", 1)
    new = [fair(h, marks(h, name, s)[0], mode).astype(float) for s in range(SEEDS)]
    base, res = d.today, {"trial": trial, "today": tell(d, d.today, h.judged), "each seed": [tell(d, a > 0, h.judged) for a in new], "families": {}}
    print("today   ", res["today"])
    for r in res["each seed"]:
        print("the new ", r)
    for f in d.families:
        r = lead_of(d, f, new, base, h.judged, TRUTHS)
        dear = dearer(d, f, new, base, h.judged, [s for s, _ in PRICES])
        r["goes on"] = r["why"] == "" and not dear
        r["why"] = r["why"] or (f"clearly more false alarms among {dear}" if dear else "")
        res["families"][f] = r
        print(f"{f:16s} " + " | ".join(f"{s} {v['wrong']:5d}: {v['today']} -> {v['new']}" for s, v in r["truths"].items()) + f" | {r.get('points')} | {'GOES ON' if r['goes on'] else 'stays: ' + r['why']}", flush=True)
    res["goes on"] = [f for f, r in res["families"].items() if r["goes on"]]
    json.dump(res, open(out, "w"), indent=1)
    print("go on to the exam:", res["goes on"])


def lead_of(d, f, seeds, base, judged, truths):
    mean, r, draws, points = np.mean(seeds, 0), {"truths": {}}, [], []
    for s in truths:
        m = judged & (d.source == s) & (d.family == f) & d.wrong
        n = int(m.sum())
        r["truths"][s] = {"wrong": n, "today": round(100 * float(base[m].mean()), 1) if n else None, "new": round(100 * float(mean[m].mean()), 1) if n else None}
        if n >= 20:
            draws.append(I.lead(d, mean, base, m)[1])
            points.append([100 * float(a[m].mean() - base[m].mean()) for a in seeds])
    if not draws:
        return {**r, "why": "fewer than 20 marked mistakes"}
    low, high = I.quant(np.mean(draws, 0))
    r["points"] = [round(float(np.mean(points)), 1), low, high]
    r["why"] = "worse for one truth" if any(np.quantile(w, .975) < 0 for w in draws) else "the interval holds zero" if low <= 0 else "" if min(np.mean(points, 0)) > 0 else "not with every seed"
    return r


def dearer(d, f, seeds, base, judged, kinds, group=None, level=.025):
    mean = np.mean(seeds, 0)
    for s in kinds:
        m = judged & ((d.source if group is None else group) == s) & (d.family == f) & ~d.wrong
        if m.any():
            back, w = I.draw(d, d.who[m], np.random.default_rng(6), 2000 if level > .01 else 10_000)
            g, n = np.bincount(back, (mean[m] - base[m]) * d.weight[m], w.shape[1]), np.bincount(back, d.weight[m], w.shape[1])
            if np.quantile((w @ g) / np.maximum(w @ n, 1e-9), level) > 0:
                return s
    return None


# ---------------------------------------------------------------------------------- for the exam and the app

def teach(out, trial, chosen, folders):
    """Fifteen small networks in one graph, five groups by three seeds, with the limits of everybody who may teach."""
    import onnx
    import onnxruntime as ort
    import torch
    h = Heard(folders)
    d = h.d
    name, mode = trial.rsplit(", ", 1)
    layer = TRIALS[name][1]
    each = [marks(h, name, s) for s in range(SEEDS)]
    z = np.mean([m for m, _ in each], 0)
    nets = [n for _, ns in each for n in ns]
    lim = limits(d, z, h.judged, mode)
    mid, way = h.layer[1][0]

    class Marks(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.register_buffer("mid", torch.from_numpy(mid))
            self.register_buffer("way", torch.from_numpy(way))
            for j, n in enumerate(nets):
                for k in ("mean", "scale", "w1", "b1", "w2"):
                    self.register_buffer(f"{k}{j}", torch.from_numpy(np.asarray(n[k], np.float32)))

        def forward(self, inner, signs, phone):
            q = torch.cat([signs, inner if layer == "full" else (inner - self.mid) @ self.way], 1) if layer else signs + 0 * inner[:, :1]
            if ROUND == 2:  # everybody in the app is asked by the ruler of the phoneticians
                q = torch.cat([q, torch.ones_like(q[:, :1])], 1)
            each_ = []
            for j, n in enumerate(nets):
                g = lambda k: getattr(self, f"{k}{j}")  # noqa: B023, E731
                each_.append((torch.relu(((q - g("mean")) * g("scale")) @ g("w1").T + g("b1")) @ g("w2") + n["b2"]).clamp(0, 2))
            return torch.stack(each_).mean(0) + 0 * phone.to(torch.float32)
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "head.onnx")
    X = d.inner([LAYER], False)
    k = np.arange(5)
    f = (torch.from_numpy(X[k]), torch.from_numpy(d.signs[k]), torch.from_numpy(d.phone[k].astype(np.int64)))
    torch.onnx.export(Marks().eval(), f, path, input_names=["inner", "signs", "phone"], output_names=["mark"], dynamic_axes={n: {0: "n"} for n in ("inner", "signs", "phone", "mark")}, opset_version=17, dynamo=False)
    assert not any(t.data_location == onnx.TensorProto.EXTERNAL for t in onnx.load(path).graph.initializer)
    number = lambda v: None if not np.isfinite(v) else round(float(v), 4)  # noqa: E731
    rule = {"version": 2, "round": ROUND, "trial": trial, "layers": [LAYER], "families": {f: {age: {"mark": number(lim[f, y][0]), "habit": number(lim[f, y][1])} for age, y in (("adult", False), ("child", True))} for f in d.families},
            "goes on": json.load(open(chosen))["goes on"], "not for sale": R.not_for_sale(R.permitted(folders, clean=True)[0])}
    json.dump(rule, open(os.path.join(out, "head.json"), "w"), indent=1)
    rest = np.flatnonzero(~np.isin(d.source, TRIALS[name][0]))  # those whom all the networks have marked
    i = np.random.default_rng(1).choice(rest if len(rest) else d.n, 3000)
    y = ort.InferenceSession(path, providers=["CPUExecutionProvider"]).run(None, {"inner": X[i], "signs": d.signs[i], "phone": d.phone[i].astype(np.int64)})[0]
    print("exported", os.path.getsize(path), "bytes" + (f", largest difference {float(np.abs(y - z[i]).max())}" if len(rest) else ""))
    print(json.dumps(rule))


def exam(out, folder, folders):
    """Everything is fixed: one look at people who taught nothing."""
    import onnxruntime as ort
    rule = json.load(open(os.path.join(folder, "head.json")))
    s = ort.InferenceSession(os.path.join(folder, "head.onnx"), providers=["CPUExecutionProvider"])
    d = I.Data(folders, clean=False)
    X = d.inner(rule["layers"], False)
    z = np.concatenate([s.run(None, {"inner": X[a:a + 4096], "signs": d.signs[a:a + 4096], "phone": d.phone[a:a + 4096].astype(np.int64)})[0] for a in range(0, d.n, 4096)])
    lim = {}
    for f in d.families:
        for age, y in (("adult", False), ("child", True)):
            v = rule["families"].get(f, {}).get(age)
            lim[f, y] = (-np.inf, 0.0) if v is None else (-np.inf if v["mark"] is None else v["mark"], np.inf if v["habit"] is None else v["habit"])
    new = told(d, z, lim)
    if rule.get("round") == 2:
        new = np.where(d.child, d.today, new)
    # Who is who: the archive by country and language, the readers by accent.
    about = {}
    for f in folders:
        for i in J.rows_of(f):
            about[R.source_of(i)[1]] = i
    who = np.array([group_of(about[w]) for w in d.who])
    base, everybody = d.today, np.ones(d.n, bool)
    ours = np.isin(who, ("Brazil", "languages like ours"))
    res = {"trial": rule["trial"], "families": {}, "groups": {}}
    for f in d.families:
        r = lead_of(d, f, [new.astype(float)] * SEEDS, base, everybody, [s for s in TRUTHS if s != "marked"])
        m = ours & (d.family == f) & d.wrong
        n = int(m.sum())
        point, w = I.lead(d, new.astype(float), base, m)
        r["ours"] = {"wrong": n, "today": round(100 * float(base[m].mean()), 1) if n else None, "new": round(100 * float(new[m].mean()), 1) if n else None, "points": None if not n else [round(point, 1), *I.quant(w)]}
        b = (who == "Brazil") & (d.family == f) & d.wrong
        r["Brazil"] = {"wrong": int(b.sum()), "today": int(base[b].sum()), "new": int(new[b].sum())}
        big = [g for g in sorted(set(who)) if len(set(d.who[who == g])) >= 8 and (ROUND == 1 or not g.startswith("teachers"))]
        dear = dearer(d, f, [new.astype(float)], base, everybody, big, who, .025 / len(big))
        went = f in rule["goes on"]
        r["why not"] = "did not go on" if not went else "fewer than 20 mistakes of ours" if n < 20 else "the interval holds zero" if I.quant(w)[0] <= 0 else f"clearly more false alarms among {dear}" if dear else ""
        r["passes"] = not r["why not"]
        res["families"][f] = r
        print(f"{'*' if went else ' '} {f:16s} ours {n:5d}: {r['ours']['today']} -> {r['ours']['new']} {r['ours']['points']} | Brazil {r['Brazil']} | {'PASSES' if r['passes'] else 'stays: ' + r['why not']}", flush=True)
    res["passes"] = [f for f, r in res["families"].items() if r["passes"]]
    mixed = np.where(np.isin(d.family, res["passes"]), new, base)
    went = np.where(np.isin(d.family, rule["goes on"]), new, base)
    print("pass the exam:", res["passes"])
    pc = lambda a, m: round(100 * I.share(a[m], d.weight[m]), 2) if m.any() else None  # noqa: E731
    print(f"\n{'':34s}people   wrong    found: today, all new, where it went on, where it passes |  false: today, all new, where it went on, where it passes")
    for g in sorted(set(who), key=lambda g: (not g.startswith("Braz"), g)):
        m = who == g
        r = res["groups"][g] = {"people": len(set(d.who[m])), "wrong": int((m & d.wrong).sum()), "found %": [pc(a, m & d.wrong) for a in (base, new, went, mixed)], "false %": [pc(a, m & ~d.wrong) for a in (base, new, went, mixed)]}
        if r["people"] >= 5:
            print(f"{g:34s}{r['people']:6d}{r['wrong']:8d}    {r['found %']}   |  {r['false %']}")
    json.dump(res, open(out, "w"), indent=1)


def group_of(i):
    if i["kind"] == "archive":
        if i["home"]:
            return "natives, " + i["accent"]
        return "Brazil" if i["country"] == "brazil" else "languages like ours" if i["language"] in ("spanish", "italian", "french", "romanian", "catalan", "portuguese", "galician") else "everybody else"
    if i["kind"] == "vctk":
        return "readers, " + i["accent"]
    if i["kind"] == "learner":
        return "teachers, children" if i["child"] else "teachers, adults"
    return {"native": "LibriSpeech", "swap": "voices"}[i["kind"]]


if __name__ == "__main__":
    a = sys.argv[1:]
    {"readers": readers, "try": lambda o, n, *f: try_(o, n, list(f)), "board": lambda o, *f: board(o, f), "families": lambda o, t, *f: families(o, t, list(f)),
     "teach": lambda o, t, c, *f: teach(o, t, c, list(f)), "exam": lambda o, h, *f: exam(o, h, list(f))}[a[0]](*a[1:])
