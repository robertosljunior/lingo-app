"""Compares grammar correctors on mistakes Brazilians make when speaking English.

usage: python eval_grammar.py <pairs.tsv> <out.json> <proofbird|gector|t5>
"""
from __future__ import annotations

import collections
import json
import re
import sys
import time


def norm(s):
    s = s.lower().replace("’", "'")
    s = re.sub(r"[^a-z0-9' ]+", " ", s)
    return re.sub(r"\s+", " ", s).strip()


def load(path):
    rows = []
    for l in open(path, encoding="utf8"):
        c = l.rstrip("\n").split("\t")
        if len(c) >= 2:
            rows.append((c[0], c[1], c[2].split("|") if len(c) > 2 else [c[1]]))
    return rows


def build(kind):
    if kind == "proofbird":
        import importlib.util
        from huggingface_hub import hf_hub_download
        rid = "proofbird/gector-bert-en"
        spec = importlib.util.spec_from_file_location("quickstart", hf_hub_download(rid, "quickstart.py", revision="v2.5.0"))
        m = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(m)
        g = m.Gector(rid)
        return lambda s: g.correct(s)[0]
    if kind == "gector":
        from gector import GECToR, predict
        from transformers import AutoTokenizer
        rid = "gotutiyan/gector-roberta-base-5k"
        model, tok = GECToR.from_pretrained(rid).eval(), AutoTokenizer.from_pretrained(rid)
        enc = lambda s: re.sub(r"([.,!?;])", r" \1", s).replace("n't", " n't").replace("'s", " 's").replace("'m", " 'm").replace("'ve", " 've").replace("'ll", " 'll").replace("'re", " 're").replace("'d", " 'd")  # noqa: E731
        dec = lambda s: re.sub(r" ([.,!?;])", r"\1", s).replace(" n't", "n't").replace(" '", "'")  # noqa: E731
        return lambda s: dec(predict(model, tok, [enc(s)], keep_confidence=0.0, min_error_prob=0.0, n_iteration=5, batch_size=1)[0])
    if kind == "t5":
        from transformers import AutoModelForSeq2SeqLM, AutoTokenizer
        rid = "Unbabel/gec-t5_small"
        tok, model = AutoTokenizer.from_pretrained("t5-small"), AutoModelForSeq2SeqLM.from_pretrained(rid).eval()

        def run(s):
            x = tok("gec: " + s, return_tensors="pt")
            return tok.decode(model.generate(**x, max_length=96, num_beams=1)[0], skip_special_tokens=True)
        return run
    raise SystemExit(kind)


def summarize(rows, outs, secs):
    cat = collections.defaultdict(lambda: [0, 0, 0])
    fixed = changed = miss = wrong = false = ok = 0
    detail = []
    for (c, src, refs), o in zip(rows, outs):
        same = norm(o) == norm(src)
        good = norm(o) in {norm(r) for r in refs}
        if c == "ok":
            ok += 1
            false += not same
        else:
            cat[c][2] += 1
            cat[c][0] += good
            cat[c][1] += not same
            fixed += good
            miss += same
            wrong += (not same and not good)
            changed += not same
        detail.append({"cat": c, "in": src, "out": o, "ok": bool(good)})
    n = len(rows) - ok
    return {"errors": n, "fixedExactly": round(fixed / n, 4), "noticed": round(changed / n, 4), "missed": round(miss / n, 4),
            "changedButNotReference": round(wrong / n, 4), "falseAlarmOnCorrect": round(false / max(ok, 1), 4),
            "secondsPerSentence": round(secs / len(rows), 3),
            "byCategory": {k: {"fixed": v[0], "noticed": v[1], "n": v[2]} for k, v in sorted(cat.items())}, "detail": detail}


def main():
    rows = load(sys.argv[1])
    f = build(sys.argv[3])
    f(rows[0][1])
    t = time.time()
    outs = [f(s) for _, s, _ in rows]
    r = summarize(rows, outs, time.time() - t)
    json.dump(r, open(sys.argv[2], "w", encoding="utf8"), indent=1, ensure_ascii=False)
    print(sys.argv[3], json.dumps({k: v for k, v in r.items() if k != "detail"}))
    for d in r["detail"]:
        if d["cat"] == "ok" and norm(d["in"]) != norm(d["out"]):
            print("  FALSE ALARM:", d["in"], "->", d["out"])
    for d in [d for d in r["detail"] if d["cat"] != "ok" and not d["ok"]][:200]:
        print(f"  {d['cat']:16s} {d['in']}  ->  {d['out']}")


if __name__ == "__main__":
    main()
