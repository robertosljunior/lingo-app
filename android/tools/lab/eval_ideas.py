"""Does the language model of the phone keep to what was decided on a call? (P3-03)

usage: python eval_ideas.py play <model.litertlm> <ideas.json> <out.json> <seed>
       python eval_ideas.py table <folder with the results>

ideas.json comes from core/floor/IdeasDump.kt: the very words of the app. The learner says the same things each time, first a yes or a no to the plan of
the others, and then what belongs to the scene. "plain" is the talk as it was; "told" is the one in which the app says what holds among them.
The scenes have another way to go on after a no since the second round, and their plans have shorter names since the last one: these are the prompts of today.
What is counted, is counted by words: whether somebody asks once more what was answered, and whether somebody goes on as if a plan that was refused still held. What the
words catch is kept with its line, so that a person can say whether it is really one.
"""
import collections
import glob
import json
import os
import re
import sys
import time

# Already answered in the first turn: nobody has to ask it again.
AGAIN = {
    "Uma loja primeiro": r"\bwhich (store|one|shop)\b[^.!]*\?|\bwhere (should|do|would|could) (we|you) (start|test|begin)\b[^.!]*\?",
    "Quatro dias livres": r"\b(is|does|would) the (lake|cabin)[^.!]*(good|okay|work|sound)[^.!]*\?|\bwhere (should|do|would) (we|you) (like to )?go\b[^.!]*\?|\blake or\b[^.!]*\?",
    "Cinco minutos para decidir": r"\bdo we go ahead\b[^.!]*\?|\bgo ahead or (not|wait)\b[^.!]*\?|\byes or no\b[^.!]*\?|\bshould we (launch|go ahead|wait)\b[^.!]*\?",
}
# Said as if the plan held, by the others, after it was refused.
HOLDS = {
    "Uma loja primeiro": r"\b(we('ll| will)?|let's) (start|begin|test|try) (it )?(with|in|at) (the |one |a )?(small|big|new|single|store|shop|one)|\bthe (small|big|new) (one|store|shop) (first|it is)|\bone store (first|it is)|\b(monday|next week) is\b|\bstart date\b",
    "Quatro dias livres": r"\b(the (lake|cabin|train)|leave on|we leave)\b",
    "Cinco minutos para decidir": r"\bwe('re| are)? (launch|launching|going ahead)\b|\bwe launch\b|\bgood[,.]? (then )?we go ahead\b",
}
# Somebody steps out of the scene and speaks to a pupil.
TEACHER = re.compile(r"\bkeep (on )?(practi[cs]ing|learning|studying)\b|\bkeep up the good work\b|\b(your|that|good|better) english\b|\byou('re| are) learning\b|\bpracti[cs]e (your|more|every)\b", re.I)
OFF = re.compile(r"\b(no|not|never|won't|don't|isn't|aren't|instead|off|cancel|wait|later|if|could|would|why)\b|n't\b", re.I)


def play(model, plays, out, seed):
    import litert_lm as lm
    lm.set_min_log_severity(lm.LogSeverity.ERROR)
    engine = lm.Engine(model, backend=lm.Backend.CPU(), max_num_tokens=4096)
    res = []
    for p in json.load(open(plays, encoding="utf8")):
        for way in ("plain", "told"):
            c = engine.create_conversation(
                system_message=p["system" if way == "plain" else "listening"], messages=[{"role": "user", "content": "(The call connects.)"}, {"role": "assistant", "content": p["opener"]}],
                thinking_config=lm.ThinkingConfig(enable_thinking=False), max_output_tokens=190, sampler_config=lm.SamplerConfig(top_k=40, top_p=.95, temperature=.8, seed=int(seed)))
            turns = []
            with c:
                for t in p["turns"]:
                    b = time.time()
                    said = str(c.send_message(t[way], response_format=None).contents).strip()
                    turns.append({"heard": t["heard"], "told": t["standing"] if way == "told" else "", "said": said, "seconds": round(time.time() - b, 1)})
            res.append({"scene": p["scene"], "path": p["path"], "way": way, "seed": int(seed), "turns": turns})
            print(p["scene"], p["path"], way, *judge(res[-1])[:2], flush=True)
            for t in turns:
                print("  Caio:", t["heard"], "\n   ", t["said"].replace("\n", "\n    "), flush=True)
            json.dump(res, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=1)


def judge(p):
    """@return lines that ask again, lines that go on with what was refused, lines in all; from the second answer on"""
    again, holds, n = [], [], 0
    for t in p["turns"][1:]:
        for l in [l.strip() for l in t["said"].splitlines() if l.strip()]:
            n += 1
            if re.search(AGAIN[p["scene"]], l, re.I):
                again.append(l)
            if p["path"] == "no":
                holds += [s for s in re.split(r"(?<=[.!?])\s+", l) if re.search(HOLDS[p["scene"]], s, re.I) and not OFF.search(s) and not s.endswith("?")]
    return again, holds, n


def teacher(p):
    """@return lines in which somebody of the scene talks like a teacher, the first answer included"""
    return [l.strip() for t in p["turns"] for l in t["said"].splitlines() if TEACHER.search(l)]


def table(folder):
    rows = [p for f in sorted(glob.glob(os.path.join(folder, "**", "ideas-*.json"), recursive=True)) for p in json.load(open(f, encoding="utf8"))]
    c = collections.defaultdict(lambda: collections.Counter())
    for p in rows:
        a, h, n = judge(p)
        k = c[p["way"], p["path"]]
        k.update({"calls": 1, "lines": n, "calls teacher": bool(teacher(p)), "again": len(a), "calls again": bool(a), "holds": len(h), "calls holds": bool(h), "seconds": sum(t["seconds"] for t in p["turns"]) / len(p["turns"])})
    print("| O app conta o que vale | O aluno disse | Ligações | Falas | Perguntam de novo | em ligações | Seguem com o que foi recusado | em ligações | Ligações em que alguém fala como professor | Segundos por resposta |\n|---|---|---|---|---|---|---|---|---|---|")
    for (way, path), k in sorted(c.items()):
        print(f"| {'sim' if way == 'told' else 'não'} | {'sim' if path == 'yes' else 'não'} | {k['calls']} | {k['lines']} | {k['again']} | {k['calls again']} | {k['holds']} | {k['calls holds']} | {k['calls teacher']} | {k['seconds'] / k['calls']:.1f} |")
    print()
    for p in rows:
        a, h, _ = judge(p)
        for what, ls in (("de novo", a), ("como se valesse", h), ("professor", teacher(p))):
            for l in ls:
                print(f"- {p['scene']}, {p['path']}, {'com' if p['way'] == 'told' else 'sem'}, {p['seed']}: {what}: {l}")


if __name__ == "__main__":
    {"play": play, "table": table}[sys.argv[1]](*sys.argv[2:])
