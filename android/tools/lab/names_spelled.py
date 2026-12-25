"""How has a Brazilian name to be written, so that a voice that reads letters says it as at home?

usage: python names_spelled.py <names.tsv of NamesBench> <folder of phonon.py fetch> <out.tsv> [voice id ...]
       python names_spelled.py search <out.tsv> <folder of phonon.py fetch> <better.tsv> [voice id ...]

Every name is said in "Hi, NAME! It's good to see you." in four ways of writing it: as it is typed, without its marks, and in the
letters of Names.spelled, with and without hyphens. The phonetic network of the app tells how well the wanted sounds are heard at the
place of the name. It is the judge of single sounds that was trained on people; what it says about a name as a whole is a guess.

"search" takes the names that no way of writing gets right, and tries others: the letters for the sounds that English has no sure
letters for, the "j" of José and the "ão" of João, and what stands between two syllables.
"""
from __future__ import annotations

import collections
import itertools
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

        from phonon import Phonon
        self.torch, self.where = torch, "cuda" if torch.cuda.is_available() else "cpu"
        self.net = AutoModelForCTC.from_pretrained(NET).to(self.where).eval()
        self.say, self.voices, self.told = Phonon(folder, "fp32"), voices, {}

    def __call__(self, form, sounds):
        """How clearly the wanted sounds are heard when the voices read [form]: 0 is as clear as can be."""
        if (form, sounds) not in self.told:
            self.told[form, sounds] = float(np.mean([self.one(form, sounds.split(), v) for v in self.voices]))
        return self.told[form, sounds]

    def one(self, form, wanted, voice):
        from scipy.signal import resample_poly

        import ctc_gop as G
        seq = lambda p: [G.PIDX[G.norm_phone(q)] for q in p]  # noqa: E731
        x = self.say(f"Hi, {form}! It's good to see you.", voice, rng=np.random.default_rng(3), delta=.3)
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
    """Other ways to write [spelled]: letters for single sounds, one at a time and together, and the joints between syllables."""
    swaps = {"zh": ["zh", "j", "sh", "zy"], "ou": ["ou", "ow", "aow", "own"], "ow": ["ow", "ou", "au"], "eh": ["eh", "e", "ay"], "ay": ["ay", "ey", "eh"], "ah": ["ah", "a", "aa"], "ee": ["ee", "i"], "uh": ["uh", "a", "ah"], "oh": ["oh", "o", "oe"]}
    forms, low = [], spelled.lower()
    here = [k for k in swaps if k in low]
    for k in here:
        for w in swaps[k]:
            forms.append(low.replace(k, w))
    for k, m in itertools.combinations(here, 2):
        for w, x in itertools.product(swaps[k][1:3], swaps[m][1:3]):
            forms.append(low.replace(k, "\0").replace(m, x).replace("\0", w))
    out = [name]
    for f in dict.fromkeys(forms or [low]):
        for joint in ("-", "", "'"):
            out.append(f.replace("-", joint).capitalize())
    return list(dict.fromkeys(out))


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


if __name__ == "__main__":
    search(*sys.argv[2:]) if sys.argv[1] == "search" else main(*sys.argv[1:])
