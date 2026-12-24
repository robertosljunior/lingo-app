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
    return f"""Invent a role-play for a learner of English. Setting: {rng.choice(PLACES)}. The learner has three goals in the conversation, one of each kind: {acts[0]}; {acts[1]}; {acts[2]}.
Each goal is a short instruction that starts with a verb, such as "Ask when it opens", "Explain why you are late" or "Describe your house".
For each goal write what the learner might say aloud:
- "yes": 4 different sentences that really fulfil the goal, with different words, not repeating the words of the goal.
- "no": 4 sentences that do NOT fulfil it but could fool somebody: one uses the same words with another meaning, one says they do not want or need it, one talks about something else in the same place, one is a vague short answer.
The learner is {rng.choice(LEVELS)}.
Reply with JSON only: {{"goals":[{{"goal":"...","yes":["...","...","...","..."],"no":["...","...","...","..."]}}, ...]}}"""


def judge_prompt(goal, said):
    return f"""In a conversation a learner of English has this goal: "{goal}"
The learner says: "{said}"
Does this sentence, by itself, fulfil the goal? Mistakes in grammar do not matter. Answer yes or no."""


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
