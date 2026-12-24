"""Invents scenes, goals and what learners might say, to teach a small network what fulfils a goal.

An open model (Qwen3 4B, Apache 2.0) writes, for each goal, sentences that fulfil it and sentences
that seem to and do not; then the same model reads every pair again, without knowing what was
intended, and only pairs where both agree are kept. Nothing from assets/scenarios.txt is shown to it:
that file is the exam.

usage: python generate.py <out dir> <scenes>      (a GPU with 15 GB; can be stopped and started again)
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
LEVELS = ["a beginner, with very short sentences and some grammar mistakes", "an elementary learner, with simple sentences and a few mistakes", "an intermediate learner, natural and mostly correct"]


def write_prompt(rng):
    acts = rng.sample(ACTS, 3)
    return f"""Invent a role-play for a learner of English. Setting: {rng.choice(PLACES)}. The learner talks to one person there and has three goals. The kinds of goal are: {acts[0]}; {acts[1]}; {acts[2]}.
Write each goal as a CONCRETE instruction about this scene, naming the thing it is about, never the kind itself. Good: "Ask when the shop opens", "Explain why you are late", "Describe the bag you lost", "Say what you want to eat". Bad: "Ask for information", "Describe a thing", "Give an opinion".
For each goal write what the learner might say aloud:
- "yes": 4 sentences that really do it. Give real details (names, times, colours, reasons). Vary the words and the grammar a lot; at least two must not use any important word of the goal.
- "no": 4 sentences a learner could really say in this scene that do NOT do it, though they are close: one uses the same words for another purpose, one asks when the goal is to tell or tells when the goal is to ask, one talks about another detail of the same thing, one refuses or says the opposite. Never write "I don't want to talk about it" or "I don't know what to say".
The learner is {rng.choice(LEVELS)}.
Reply with JSON only: {{"goals":[{{"goal":"...","yes":["...","...","...","..."],"no":["...","...","...","..."]}}, ...]}}"""


def judge_prompt(goal, said):
    return f"""A learner of English is practising a conversation. The task on the screen is: "{goal}"
The learner says: "{said}"
Has the learner done the task with these words? Grammar mistakes do not matter, and the task does not have to be mentioned: doing it is enough. If the words do something else, or are only about the same subject, it is not done. Answer yes or no."""


# Pairs judged by hand, to know whether the judge can be trusted before it judges thousands.
CHECK = [
    ("Compare the two bikes", "The red one is lighter but the blue one is faster.", 1), ("Compare the two bikes", "I like bikes.", 0), ("Ask when the shop opens", "What time can I come in tomorrow morning?", 1),
    ("Ask when the shop opens", "The shop opens at nine.", 0), ("Ask when the shop opens", "Do you sell umbrellas?", 0), ("Explain why you are late", "There was an accident on the bridge and the bus didn't move.", 1),
    ("Explain why you are late", "I am never late.", 0), ("Explain why you are late", "When does it start?", 0), ("Ask how much the lamp is", "What do you want for this lamp?", 1), ("Ask how much the lamp is", "The lamp is too big for me.", 0),
    ("Ask how much the lamp is", "I don't need the price, thanks.", 0), ("Tell the coach what hurts", "It's my left knee, when I run.", 1), ("Tell the coach what hurts", "Can I drink some water?", 0), ("Give the driver an address", "Take me to 12 Green Street, please.", 1),
    ("Give the driver an address", "How long does it take?", 0), ("Say what you want to eat", "The soup for me, and some bread.", 1), ("Say what you want to eat", "I ate at home.", 0), ("Suggest a day to meet", "How about Friday after work?", 1),
    ("Suggest a day to meet", "We met on Friday.", 0), ("Describe your sister", "She has short hair and she laughs all the time.", 1), ("Describe your sister", "My sister called me yesterday.", 0), ("Thank the nurse for the help", "You were so kind to me, really.", 1),
    ("Thank the nurse for the help", "Can you help me?", 0), ("Refuse the offer politely", "It's very nice of you, but I can't accept.", 1), ("Refuse the offer politely", "Yes, I'd love to!", 0), ("Ask to change your seat", "Is it possible to sit next to the window?", 1),
]


class Writer:
    def __init__(self):
        self.tok = AutoTokenizer.from_pretrained(MODEL, padding_side="left")
        self.net = AutoModelForCausalLM.from_pretrained(MODEL, dtype=torch.float16, device_map="cuda").eval()
        self.yes, self.no = (self.tok.encode(w, add_special_tokens=False)[0] for w in ("yes", "no"))
        self.Yes, self.No = (self.tok.encode(w, add_special_tokens=False)[0] for w in ("Yes", "No"))

    def batch(self, prompts):
        text = [self.tok.apply_chat_template([{"role": "user", "content": p}], tokenize=False, add_generation_prompt=True, enable_thinking=False) for p in prompts]
        return self.tok(text, return_tensors="pt", padding=True).to("cuda")

    @torch.inference_mode()
    def write(self, prompts):
        x = self.batch(prompts)
        y = self.net.generate(**x, max_new_tokens=620, do_sample=True, temperature=.9, top_p=.95, pad_token_id=self.tok.eos_token_id)
        return self.tok.batch_decode(y[:, x["input_ids"].shape[1]:], skip_special_tokens=True)

    @torch.inference_mode()
    def judge(self, pairs):
        out = []
        for i in range(0, len(pairs), 64):
            z = self.net(**self.batch([judge_prompt(g, s) for g, s in pairs[i:i + 64]]), logits_to_keep=1).logits[:, -1].float()
            a, b = torch.logaddexp(z[:, self.yes], z[:, self.Yes]), torch.logaddexp(z[:, self.no], z[:, self.No])
            out += torch.sigmoid(a - b).tolist()
        return out


def read(raw):
    m = re.search(r"\{.*\}", raw, re.S)
    try:
        goals = json.loads(m.group(0))["goals"] if m else []
        return [g for g in goals if isinstance(g["goal"], str) and all(isinstance(s, str) and 1 < len(s) < 200 for s in g["yes"] + g["no"]) and g["yes"] and g["no"]]
    except (ValueError, KeyError, TypeError):
        return []


def main():
    out, wanted = sys.argv[1], int(sys.argv[2])
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "scenes.jsonl")
    done = sum(1 for _ in open(path, encoding="utf8")) if os.path.exists(path) else 0
    rng = random.Random(1000 + done)
    torch.manual_seed(1000 + done)
    w = Writer()
    marks = w.judge([(g, x) for g, x, _ in CHECK])
    for (g, x, y), p in zip(CHECK, marks):
        if (p > .5) != bool(y):
            print(f"judge disagrees with me: {p:.2f} [{g}] {x}")
    print("judge agrees with", sum((p > .5) == bool(y) for (*_, y), p in zip(CHECK, marks)), "of", len(CHECK), flush=True)
    while done < wanted:
        scenes = [s for s in map(read, w.write([write_prompt(rng) for _ in range(24)])) if len(s) >= 2]
        pairs = []
        for s in scenes:
            for k, g in enumerate(s):
                pairs += [(g["goal"], x) for x in g["yes"] + g["no"]]
                # What fulfils one goal of the scene is usually nothing for the others; the judge says when it is.
                pairs += [(g["goal"], x) for j, o in enumerate(s) if j != k for x in o["yes"][:2]]
        p = iter(w.judge(pairs))
        with open(path, "a", encoding="utf8") as f:
            for s in scenes:
                rows = []
                for k, g in enumerate(s):
                    rows += [[g["goal"], x, kind, round(next(p), 3)] for kind in ("yes", "no") for x in g[kind]]
                    rows += [[g["goal"], x, "rival", round(next(p), 3)] for j, o in enumerate(s) if j != k for x in o["yes"][:2]]
                f.write(json.dumps(rows) + "\n")
                done += 1
        print(done, "scenes", flush=True)


if __name__ == "__main__":
    main()
