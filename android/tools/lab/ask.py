"""Questions that learners could ask in the scenes of the app, written by a model that has not seen how the app expects them.

  own      one answer of the scene fits. The model writes it from that answer alone; later, with all the answers of the
           scene in front of it, it has to pick the same one again, or the question is thrown away
  unknown  it belongs to the scene, and none of the answers fits: the app should say so, and not answer something else

They are the exam of Answers.kt (core/…/bench/AskedBench.kt). Whoever writes more ways to ask into scenarios.txt must not read
them first: half of the scenes may be looked at, the other half only counts.

usage: python ask.py <scenarios.txt> <url of a llama-server> <out.jsonl> <shard> <shards>
"""
import json
import random
import re
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

LETTERS = "ABCDEFGHIJKLMNOPQRST"
LEVELS = ["a beginner: very short and simple questions, sometimes with a small mistake", "an elementary learner: simple questions", "an intermediate learner: natural questions, sometimes indirect and polite"]


def scenes(path):
    out = []
    for line in open(path, encoding="utf8"):
        line = line.strip()
        if line.startswith("## "):
            h = [x.strip() for x in line[3:].split("|")]
            out.append({"title": h[1], "place": h[2], "learner": h[3], "partner": h[4], "facts": []})
        elif re.match(r"@\d* ", line):
            head, answer = line.split("=>")
            out[-1]["facts"].append({"from": int(re.match(r"@(\d*) ", line).group(1) or 1), "answer": answer.strip()})
    return out


class Model:
    def __init__(self, url):
        self.url = url

    def ask(self, prompt, heat, most):
        body = {"messages": [{"role": "user", "content": prompt}], "temperature": heat, "top_p": .95, "max_tokens": most, "cache_prompt": True, "chat_template_kwargs": {"enable_thinking": False}}
        r = urllib.request.Request(self.url + "/v1/chat/completions", json.dumps(body).encode(), {"Content-Type": "application/json"})
        with urllib.request.urlopen(r, timeout=600) as a:
            return json.load(a)["choices"][0]["message"]["content"]


def lines(raw):
    out = [re.sub(r"^[-*\d.)\s]+", "", l).strip().strip('"').strip() for l in raw.split("\n") if l.strip()]
    return [l for l in dict.fromkeys(out) if 1 < len(l.split()) <= 18 and re.search("[a-z]", l)]


def setting(s):
    return f"A learner of English plays a conversation. The place: {s['place']}. The learner is {s['learner']}. The other person is {s['partner']}."


def written(s, answer, level):
    return f"""{setting(s)}
The learner asks something, and the other person answers: "{answer}"
What did the learner ask? The learner is {level}. Write 4 questions that people really ask and that get this answer, with very different words. Do not use words that only the answer can know.
One per line, only the questions."""


def strange(s, level):
    told = " ".join(f"({i + 1}) {f['answer']}" for i, f in enumerate(s["facts"]))
    return f"""{setting(s)}
The other person has only prepared these answers: {told}
Write 6 other questions that the learner may well ask in this place and that none of these answers fits. The learner is {level}.
One per line, only the questions."""


def judged(s, question, order):
    options = "\n".join(f"{LETTERS[i]}: {s['facts'][k]['answer']}" for i, k in enumerate(order))
    return f"""{setting(s)}
The learner asks: "{question}"
Which of these answers says what the learner wants to know?
{options}
{LETTERS[len(order)]}: none of them really answers it
Answer with one letter."""


def main():
    path, url, out, shard, shards = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
    m = Model(url)
    pool = ThreadPoolExecutor(4)
    kept = lost = 0
    with open(out, "w", encoding="utf8") as f:
        for n, s in enumerate(scenes(path)):
            if n % shards != shard or not s["facts"]:
                continue
            rng = random.Random(100 + n)
            jobs = [(k, written(s, x["answer"], rng.choice(LEVELS))) for k, x in enumerate(s["facts"])] + [(-1, strange(s, rng.choice(LEVELS)))]
            texts = list(pool.map(lambda j: m.ask(j[1], .8, 160), jobs))
            asked = [(k, q) for (k, _), t in zip(jobs, texts) for q in lines(t)[:6 if k < 0 else 4]]
            # The order of the answers must not help: every question sees them in another one.
            orders = [rng.sample(range(len(s["facts"])), len(s["facts"])) for _ in asked]
            says = list(pool.map(lambda a: m.ask(judged(s, a[0][1], a[1]), 0, 3), zip(asked, orders)))
            for (k, q), order, letter in zip(asked, orders, says):
                i = LETTERS.find(letter.strip()[:1].upper() or "?")
                picked = order[i] if 0 <= i < len(order) else -1
                ok = picked == k and i >= 0
                kept, lost = kept + ok, lost + (not ok)
                f.write(json.dumps({"scene": n, "title": s["title"], "fact": k, "question": q, "picked": picked, "ok": ok}, ensure_ascii=False) + "\n")
            f.flush()
            print(n, s["title"], "kept", kept, "thrown away", lost, flush=True)


if __name__ == "__main__":
    main()
