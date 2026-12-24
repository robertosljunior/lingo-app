"""Invents goals for conversations and what learners might say, to teach a small network what fulfils a goal.

An open model (Qwen3 4B, Apache 2.0) first lists what a learner may have to do in a place, then writes
sentences that do each thing and sentences that only seem to. What does one thing is also tried on its
neighbours of the same place. The same model then reads every pair again, without knowing what was
intended, and training keeps only the pairs where both agree. Nothing from assets/scenarios.txt is
shown to it: that file is the exam.

usage: python generate.py <out dir> <places>      (a GPU with 15 GB; can be stopped and started again)
"""
import json
import os
import random
import re
import sys

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

MODEL = "Qwen/Qwen3-4B"
PLACES = ("airport, train, bus, taxi, hotel, campsite, restaurant, bakery, street market, supermarket, clothes shop, bookshop, pharmacy, hospital, dentist, vet, gym, football field, swimming pool, beach, mountain, farm, zoo, "
          "museum, theatre, cinema, concert, library, school, university, office, meeting, job interview, factory, bank, post office, police station, city hall, hairdresser, garage, repair shop, phone call, video call, "
          "family dinner, wedding, birthday party, neighbour's door, flat to rent, kitchen, garden, video game, treasure hunt, space trip, magic castle, detective story, radio show, news report, museum tour, language class, "
          "first date, old friend, lost pet, broken computer, online order, sports club, volunteer work, moving house, camping night, cooking contest, science lesson, art class, music lesson").split(", ")
ACTS = ("ask for a piece of information|ask for a thing or a favour|say a personal fact|describe a thing or a person|explain a problem|tell what happened|give a reason|give an opinion|agree or refuse|suggest a plan|"
        "make a choice|say how they feel|apologise or thank|give an instruction|compare two things|make a promise or an offer|check that they understood|talk about the future").split("|")
LEVELS = ["a beginner: very short sentences, some grammar mistakes", "an elementary learner: simple sentences, a few mistakes", "an intermediate learner: natural and mostly correct"]
# Written by hand and not taken from the app. Only a few are shown each time, and none may be copied.
SHAPES = ("Ask how long the repair takes|Say which floor you live on|Explain why you want to leave the team|Ask to borrow a ladder|Describe the noise in your kitchen|Tell what the dog did|Give two reasons to visit your town|"
          "Refuse the second offer politely|Ask who is coming on Sunday|Say what you will bring|Choose a colour for the wall|Apologise for the broken cup|Suggest a cheaper place|Check the number of the platform|"
          "Say how your back feels|Compare the two phones|Promise to call before nine|Thank the coach and say goodbye|Ask if children can come in|Explain how to feed the fish|Say what you liked about the show|"
          "Ask for a smaller size|Tell a funny memory of your grandfather|Warn them about the wet floor|Say where you left the keys|Ask what the teacher said|Say how often you practise|Agree on a time|"
          "Complain about the cold food|Describe your ideal weekend").split("|")
PER_PLACE = 10


def goals_prompt(rng):
    shapes = "; ".join(rng.sample(SHAPES, 4))
    return f"""A learner of English will play conversations in this setting: {rng.choice(PLACES)}. List {PER_PLACE} different things the learner may have to do while talking there. Mix these kinds: {"; ".join(rng.sample(ACTS, 5))}.
Each is a short instruction of 3 to 9 words that starts with a verb and names something concrete of the setting. The style is like: {shapes}. Do not copy these.
One per line, no numbers, nothing else."""


def said_prompt(goal, rng):
    return f"""A learner of English is in a conversation and has this task: "{goal}"
Write what the learner might say aloud. The learner is {rng.choice(LEVELS)}.
First the word YES, then 6 different sentences that do the task, one per line. Use real details, very different words and grammar, short and long, direct and indirect; at least three must not use the main words of the task.
Then the word NO, then 4 sentences that sound close to it but do not do the task: other purposes, a question instead of an answer or the other way round, another detail, the opposite.
Only the sentences, no numbers, no comments."""


def judge_prompt(goal, said):
    return f"""A learner of English is practising a conversation. The task on the screen is: "{goal}"
The learner says: "{said}"
Has the learner done the task with these words? Grammar mistakes do not matter, and indirect or polite ways count. If the task is to ask, only a question or a request does it, not telling the answer; if the task is to tell, a question does not do it. Being about the same subject is not enough. Answer yes or no."""


# Pairs judged by hand, to know whether the judge can be trusted before it judges thousands.
CHECK = [
    ("Compare the two bikes", "The red one is lighter but the blue one is faster.", 1), ("Compare the two bikes", "I like bikes.", 0), ("Ask when the shop opens", "What time can I come in tomorrow morning?", 1),
    ("Ask when the shop opens", "The shop opens at nine.", 0), ("Ask when the shop opens", "Do you sell umbrellas?", 0), ("Explain why you are late", "There was an accident on the bridge and the bus didn't move.", 1),
    ("Explain why you are late", "I am never late.", 0), ("Explain why you are late", "When does it start?", 0), ("Ask how much the lamp is", "What do you want for this lamp?", 1), ("Ask how much the lamp is", "The lamp is too big for me.", 0),
    ("Ask how much the lamp is", "I don't need the price, thanks.", 0), ("Tell the coach what hurts", "It's my left knee, when I run.", 1), ("Tell the coach what hurts", "Can I drink some water?", 0),
    ("Give the driver an address", "Take me to 12 Green Street, please.", 1), ("Give the driver an address", "How long does it take?", 0), ("Say what you want to eat", "The soup for me, and some bread.", 1),
    ("Say what you want to eat", "I ate at home.", 0), ("Suggest a day to meet", "How about Friday after work?", 1), ("Suggest a day to meet", "We met on Friday.", 0),
    ("Describe your sister", "She has short hair and she laughs all the time.", 1), ("Describe your sister", "My sister called me yesterday.", 0), ("Thank the nurse for the help", "You were so kind to me, really.", 1),
    ("Thank the nurse for the help", "Can you help me?", 0), ("Refuse the offer politely", "It's very nice of you, but I can't accept.", 1), ("Refuse the offer politely", "Yes, I'd love to!", 0),
    ("Ask to change your seat", "Is it possible to sit next to the window?", 1),
]


class Writer:
    def __init__(self):
        self.tok = AutoTokenizer.from_pretrained(MODEL, padding_side="left")
        self.net = AutoModelForCausalLM.from_pretrained(MODEL, dtype=torch.float16, device_map="cuda").eval()
        self.yes, self.no, self.Yes, self.No = (self.tok.encode(w, add_special_tokens=False)[0] for w in ("yes", "no", "Yes", "No"))

    def batch(self, prompts):
        text = [self.tok.apply_chat_template([{"role": "user", "content": p}], tokenize=False, add_generation_prompt=True, enable_thinking=False) for p in prompts]
        return self.tok(text, return_tensors="pt", padding=True).to("cuda")

    @torch.inference_mode()
    def write(self, prompts, longest):
        x = self.batch(prompts)
        y = self.net.generate(**x, max_new_tokens=longest, do_sample=True, temperature=.9, top_p=.95, pad_token_id=self.tok.eos_token_id)
        return self.tok.batch_decode(y[:, x["input_ids"].shape[1]:], skip_special_tokens=True)

    @torch.inference_mode()
    def judge(self, pairs):
        # Sentences of the same length travel together, so less time goes into padding.
        order = sorted(range(len(pairs)), key=lambda i: len(pairs[i][0]) + len(pairs[i][1]))
        out = [0.0] * len(pairs)
        for i in range(0, len(order), 64):
            part = order[i:i + 64]
            z = self.net(**self.batch([judge_prompt(*pairs[k]) for k in part]), logits_to_keep=1).logits[:, -1].float()
            a, b = torch.logaddexp(z[:, self.yes], z[:, self.Yes]), torch.logaddexp(z[:, self.no], z[:, self.No])
            for k, p in zip(part, torch.sigmoid(a - b).tolist()):
                out[k] = p
        return out


def lines(raw):
    return [re.sub(r"^[-*\d.)\s]+", "", l).strip().strip('"').strip() for l in raw.split("\n") if l.strip()]


def two_lists(raw):
    yes, no, now = [], [], None
    for l in lines(raw):
        word = l.strip(":* ").upper()
        if word in ("YES", "NO"):
            now = yes if word == "YES" else no
        elif now is not None and 1 < len(l) < 180 and re.search("[a-z]", l):
            now.append(l)
    return yes[:6], no[:4]


def main():
    out, wanted = sys.argv[1], int(sys.argv[2])
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "scenes.jsonl")
    old = [json.loads(l) for l in open(path, encoding="utf8")] if os.path.exists(path) else []
    done, seen = len(old), {r[0].lower() for s in old for r in s} | {s.lower() for s in SHAPES}
    rng = random.Random(1000 + done)
    torch.manual_seed(1000 + done)
    w = Writer()
    marks = w.judge([(g, x) for g, x, _ in CHECK])
    for (g, x, y), p in zip(CHECK, marks):
        if (p > .5) != bool(y):
            print(f"judge disagrees with me: {p:.2f} [{g}] {x}")
    print("judge agrees with", sum((p > .5) == bool(y) for (*_, y), p in zip(CHECK, marks)), "of", len(CHECK), flush=True)
    while done < wanted:
        places = []
        for raw in w.write([goals_prompt(rng) for _ in range(8)], 170):
            gs = [g.rstrip(".") for g in lines(raw) if 3 <= len(g.split()) <= 10]
            gs = [g for g in dict.fromkeys(gs) if g.lower() not in seen][:PER_PLACE]
            seen |= {g.lower() for g in gs}
            if len(gs) >= 4:
                places.append(gs)
        flat = [g for gs in places for g in gs]
        texts = [t for i in range(0, len(flat), 40) for t in w.write([said_prompt(g, rng) for g in flat[i:i + 40]], 230)]
        said = dict(zip(flat, map(two_lists, texts)))
        rows = []
        for gs in places:
            here = []
            for g in gs:
                here += [[g, x, "yes"] for x in said[g][0]] + [[g, x, "no"] for x in said[g][1]]
                others = [x for o in gs if o != g for x in said[o][0]]
                here += [[g, x, "rival"] for x in rng.sample(others, min(7, len(others)))]
            rows.append(here)
        p = iter(w.judge([(g, x) for h in rows for g, x, _ in h]))
        with open(path, "a", encoding="utf8") as f:
            for h in rows:
                f.write(json.dumps([[*r, round(next(p), 3)] for r in h]) + "\n")
                done += 1
        print(done, "places", flush=True)


if __name__ == "__main__":
    main()
