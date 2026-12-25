"""How has a Brazilian name to be written, so that a voice that reads letters says it as at home?

usage: python names_spelled.py <names.tsv of NamesBench> <folder of phonon.py fetch> <out.tsv> [voice id ...]
       python names_spelled.py search <out.tsv> <folder of phonon.py fetch> <better.tsv> [voice id ...]
       python names_spelled.py pocket <names.tsv of NamesBench> <better.tsv> <folder with Pocket and refs> <names.tsv of the app>

Every name is said in "Hi, NAME! It's good to see you." in four ways of writing it: as it is typed, without its marks, and in the
letters of Names.spelled, with and without hyphens. The phonetic network of the app tells how well the wanted sounds are heard at the
place of the name. It is the judge of single sounds that was trained on people; what it says about a name as a whole is a guess.

"search" takes the names that no way of writing gets right, and tries others: the letters for the sounds that English has no sure
letters for, the "j" of José and the "ão" of João, and what stands between two syllables.

"pocket" lets the two voices of the app that read letters today, Grace and Marcus, say what was found, and writes for each name the way
that is best for all of them.
"""
from __future__ import annotations

import collections
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
NET = "mouthfool/wav2vec2-xls-r-300m-english-phoneme"
BEFORE, AFTER = "HH AY".split(), "IH T S G UH D T AH S IY Y UW".split()
FORMS = ["as typed", "without marks", "spelled", "spelled in one"]


class Judge:
    def __init__(self, folder, voices):
        import torch
        from transformers import AutoModelForCTC
        self.torch, self.where = torch, "cuda" if torch.cuda.is_available() else "cpu"
        self.net = AutoModelForCTC.from_pretrained(NET).to(self.where).eval()
        self.voices, self.told = voices, {}
        if folder:
            from phonon import Phonon
            self.say = Phonon(folder, "fp32")

    def __call__(self, form, sounds):
        """How clearly the wanted sounds are heard when the voices read [form]: 0 is as clear as can be."""
        if (form, sounds) not in self.told:
            self.told[form, sounds] = float(np.mean([self.one(form, sounds.split(), v) for v in self.voices]))
        return self.told[form, sounds]

    def one(self, form, wanted, voice):
        return self.hear(self.say(f"Hi, {form}! It's good to see you.", voice, rng=np.random.default_rng(3), delta=.3), wanted)

    def hear(self, x, wanted):
        """[x] is "Hi, NAME! It's good to see you." at 24,000 samples a second."""
        from scipy.signal import resample_poly

        import ctc_gop as G
        seq = lambda p: [G.PIDX[G.norm_phone(q)] for q in p]  # noqa: E731
        y = resample_poly(x, 2, 3).astype(np.float32)
        with self.torch.inference_mode():
            z = self.net(self.torch.from_numpy((y - y.mean()) / np.sqrt(y.var() + 1e-7))[None].to(self.where)).logits[0].float()
        ph, bl = G.fold(self.torch.log_softmax(z, -1).cpu().numpy())
        all_ = seq(BEFORE + wanted + AFTER)
        if len(bl) < len(all_):
            return -10.0
        spans = G.viterbi(ph, bl, all_)[len(BEFORE):len(BEFORE) + len(wanted)]
        best = np.maximum(ph.max(1), bl)
        # Of each sound its clearest moment, against whatever else was heard there.
        return float(np.mean([max(ph[t, k] - best[t] for t in range(a, b + 1)) if a >= 0 else -10 for (a, b), k in zip(spans, seq(wanted))]))


def main(table, folder, out, *voices):
    judge = Judge(folder, voices)
    total, rows = collections.defaultdict(list), []
    for name, sounds, kind, plain, spelled, joined in (l.rstrip("\n").split("\t") for l in open(table, encoding="utf8")):
        got = [judge(form, sounds) for form in (name, plain, spelled, joined)]
        for f, g in zip(FORMS, got):
            total[kind, f].append(g)
        rows.append([name, kind, sounds, spelled] + [f"{g:.2f}" for g in got])
        print("\t".join(rows[-1]), flush=True)
    with open(out, "w", encoding="utf8") as o:
        o.write("\t".join(["name", "kind", "sounds", "spelled"] + FORMS) + "\n" + "\n".join("\t".join(r) for r in rows) + "\n")
    for kind in dict.fromkeys(k for k, _ in total):
        print(kind, len(total[kind, FORMS[0]]), "names:", ", ".join(f"{f} {np.mean(total[kind, f]):.2f}" for f in FORMS))


def others(name, spelled):
    """Other ways to write [spelled]: other letters for one sound at a time, with and without a joint between the syllables."""
    swaps = {"zh": ["j", "sh", "zy"], "ou": ["ow", "aow", "own"], "ow": ["ou", "au"], "eh": ["e", "ay"], "ay": ["ey", "eh"], "ah": ["a", "aa"], "ee": ["i"], "uh": ["a", "ah"], "oh": ["o"]}
    low = spelled.lower()
    forms = [low] + [low.replace(k, w) for k in swaps if k in low for w in swaps[k]]
    return list(dict.fromkeys([name] + [f.replace("-", joint).capitalize() for f in dict.fromkeys(forms) for joint in ("-", "")]))


def search(table, folder, out, *voices):
    judge = Judge(folder, voices[:1])
    all_ = Judge.__new__(Judge)
    all_.__dict__.update(judge.__dict__, voices=voices, told={})
    done = []
    for l in open(table, encoding="utf8").read().splitlines()[1:]:
        name, kind, sounds, spelled, *got = l.split("\t")
        best = max(range(4), key=lambda k: float(got[k]) + (.05 if k == 0 else 0))
        form, mark = [name, None, spelled, spelled.replace("-", "").capitalize()][best] or name, float(got[best])
        if mark < -.4:
            # One voice looks through all of them, and all voices judge its favourites.
            some = sorted(others(name, spelled), key=lambda f: -judge(f, sounds))[:4]
            top = max(some, key=lambda f: all_(f, sounds))
            if all_(top, sounds) > mark + .1:
                form, mark = top, all_(top, sounds)
        done.append((name, form, f"{mark:.2f}", got[0]))
        print("\t".join(done[-1]), flush=True)
    open(out, "w", encoding="utf8").write("\n".join("\t".join(d) for d in done) + "\n")
    print("as typed", round(np.mean([float(d[3]) for d in done]), 2), "- best of all", round(np.mean([float(d[2]) for d in done]), 2))


def pocket(table, better, folder, out):
    import voice_rivals as R
    judge, voices = Judge(None, ()), R.pocket(folder, True)
    cells = lambda path: [l.split("\t") for l in open(path, encoding="utf8").read().splitlines() if l]  # noqa: E731
    found = {n: (form, float(mark), float(typed)) for n, form, mark, typed in cells(better)}
    told, lines = collections.defaultdict(list), []
    for name, sounds, kind, plain, spelled, _ in cells(table):
        if name not in found:
            continue
        form, mark, typed = found[name]
        # They never say a thing twice in the same way: three times each.
        got = {f: float(np.mean([judge.hear(say(f"Hi, {f}! It's good to see you.")[0], sounds.split()) for say in voices.values() for _ in range(3)])) for f in dict.fromkeys((name, form, spelled))}
        for k, f in (("as typed", name), ("as found", form), ("spelled", spelled)):
            told[k].append(got[f])
        # The found form stays, unless these two say it clearly worse than the name as it was typed and the others hardly gain by it.
        pick = form if got[form] >= got[name] - .2 or mark - typed > got[name] - got[form] else name
        lines.append(f"{plain.lower()}\t{pick}")
        print(name, kind, "typed", f"{got[name]:.2f}", "found", form, f"{got[form]:.2f}", "spelled", f"{got[spelled]:.2f}", "->", pick, flush=True)
    open(out, "w", encoding="utf8", newline="\n").write("\n".join(lines) + "\n")
    print(len(lines), "names, by Grace and Marcus:", ", ".join(f"{k} {np.mean(v):.2f}" for k, v in told.items()))


if __name__ == "__main__":
    {"search": search, "pocket": pocket}[sys.argv[1]](*sys.argv[2:]) if sys.argv[1] in ("search", "pocket") else main(*sys.argv[1:])
