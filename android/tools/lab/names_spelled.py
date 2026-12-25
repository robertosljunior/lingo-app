"""How has a Brazilian name to be written, so that a voice that reads letters says it as at home?

usage: python names_spelled.py <names.tsv of NamesBench> <folder of phonon.py fetch> <out.tsv> [voice id ...]

Every name is said in "Hi, NAME! It's good to see you." in four ways of writing it: as it is typed, without its marks, and in the
letters of Names.spelled, with and without hyphens. The phonetic network of the app tells how well the wanted sounds are heard at the
place of the name. It is the judge of single sounds that was trained on people; what it says about a name as a whole is a guess.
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


def main(table, folder, out, *voices):
    import torch
    from scipy.signal import resample_poly
    from transformers import AutoModelForCTC

    import ctc_gop as G
    from phonon import Phonon
    where = "cuda" if torch.cuda.is_available() else "cpu"
    net = AutoModelForCTC.from_pretrained(NET).to(where).eval()
    say = Phonon(folder, "fp32")
    names = [l.rstrip("\n").split("\t") for l in open(table, encoding="utf8")]
    seq = lambda p: [G.PIDX[G.norm_phone(q)] for q in p]  # noqa: E731
    total, rows = collections.defaultdict(list), []
    for name, sounds, kind, plain, spelled, joined in names:
        wanted, got = sounds.split(), []
        for form in (name, plain, spelled, joined):
            marks = []
            for v in voices:
                x = say(f"Hi, {form}! It's good to see you.", v, rng=np.random.default_rng(3), delta=.3)
                y = resample_poly(x, 2, 3).astype(np.float32)
                with torch.inference_mode():
                    z = net(torch.from_numpy((y - y.mean()) / np.sqrt(y.var() + 1e-7))[None].to(where)).logits[0].float()
                ph, bl = G.fold(torch.log_softmax(z, -1).cpu().numpy())
                all_ = seq(BEFORE + wanted + AFTER)
                if len(bl) < len(all_):
                    marks.append(-10.0)
                    continue
                spans = G.viterbi(ph, bl, all_)[len(BEFORE):len(BEFORE) + len(wanted)]
                best = np.maximum(ph.max(1), bl)
                # Of each sound its clearest moment, against whatever else was heard there.
                marks.append(float(np.mean([max(ph[t, k] - best[t] for t in range(a, b + 1)) if a >= 0 else -10 for (a, b), k in zip(spans, seq(wanted))])))
            got.append(float(np.mean(marks)))
        for f, g in zip(FORMS, got):
            total[kind, f].append(g)
        rows.append([name, kind, sounds, spelled] + [f"{g:.2f}" for g in got])
        print("\t".join(rows[-1]), flush=True)
    with open(out, "w", encoding="utf8") as o:
        o.write("\t".join(["name", "kind", "sounds", "spelled"] + FORMS) + "\n" + "\n".join("\t".join(r) for r in rows) + "\n")
    for kind in dict.fromkeys(k for k, _ in total):
        print(kind, len(total[kind, FORMS[0]]), "names:", ", ".join(f"{f} {np.mean(total[kind, f]):.2f}" for f in FORMS))


if __name__ == "__main__":
    main(*sys.argv[1:])
