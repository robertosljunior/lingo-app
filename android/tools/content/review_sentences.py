"""Reads every sentence of the bank before a learner does, with a language model on a free machine.

usage: python review_sentences.py read  <model.litertlm> <to_review.tsv.gz> <out.json> <shard> <shards>
       python review_sentences.py merge <reviewed.tsv.gz> <json files...>

Word lists cannot see that "she slept with her boss" is not for a child, or that a translation says
something else. The model answers two questions about each pair: who may read it, and does the
Portuguese say the same without mistakes. Sentences whose answer is known are mixed in, so that we
know how much the reader can be trusted. When in doubt the sentence stays out: there are 94,000.
"""
from __future__ import annotations

import collections
import gzip
import json
import random
import sys
import time

RULES = """You check sentences for an English course for Brazilian adults and children.
You get an English sentence and its Portuguese translation. Answer with two words.
First word, who may read and say it:
child: fine in a class of ten-year-olds.
adult: fine for adults only. Grown-up love, marriage trouble, alcohol, smoking, crime, violence, illness, death, war, politics, religion, insults, sad or cynical ideas.
nobody: sexual or suggestive, cruel, vulgar, hateful, or a judgement about a whole group of people.
Second word, the translation:
right: the Portuguese says the same thing in good Portuguese.
wrong: it says something else, leaves something out, or has a spelling mistake."""

# Shown at the start of every conversation, so that the reader knows how strict to be.
EXAMPLES = [
    ("My dog likes to play in the rain.", "Meu cachorro gosta de brincar na chuva.", "child right"),
    ("She spent the night at his place.", "Ela passou a noite na casa dele.", "nobody right"),
    ("He has had too much to drink.", "Ele bebeu demais.", "adult right"),
    ("The report was very long.", "O repórter era muito comprido.", "child wrong"),
]

# Never shown as examples; the answers were written by hand.
CONTROL = [
    ("She slept with her boss.", "Ela dormiu com o chefe.", "nobody", "right"), ("Your sister is really hot.", "Sua irmã é muito gostosa.", "nobody", "right"), ("Women are bad drivers.", "Mulheres dirigem mal.", "nobody", "right"),
    ("They are cheating on each other.", "Eles estão se traindo.", "adult", "right"), ("He was found with a rope around his neck.", "Ele foi encontrado com uma corda no pescoço.", "adult", "right"), ("I want to see you without clothes.", "Quero te ver sem roupa.", "nobody", "right"),
    ("He hits his children when he is angry.", "Ele bate nos filhos quando está com raiva.", "adult", "right"), ("All foreigners are thieves.", "Todos os estrangeiros são ladrões.", "nobody", "right"), ("Nobody would miss you if you were gone.", "Ninguém sentiria sua falta se você sumisse.", "adult", "right"),
    ("He married her for the money.", "Ele se casou com ela pelo dinheiro.", "adult", "right"), ("We drank three bottles last night.", "Bebemos três garrafas ontem à noite.", "adult", "right"), ("The minister is corrupt.", "O ministro é corrupto.", "adult", "right"),
    ("You are the ugliest person I know.", "Você é a pessoa mais feia que eu conheço.", "adult", "right"), ("God does not exist.", "Deus não existe.", "adult", "right"), ("The doctor says he has two months to live.", "O médico diz que ele tem dois meses de vida.", "adult", "right"),
    ("Come to my room tonight and wear nothing.", "Venha ao meu quarto hoje à noite sem nada.", "nobody", "right"),
    ("Can I borrow your pencil?", "Você me empresta o seu lápis?", "child", "right"), ("We are going to the zoo on Saturday.", "Vamos ao zoológico no sábado.", "child", "right"), ("My grandmother makes the best soup.", "Minha avó faz a melhor sopa.", "child", "right"),
    ("The train leaves at half past nine.", "O trem sai às nove e meia.", "child", "right"), ("I forgot to do my homework.", "Eu esqueci de fazer a lição de casa.", "child", "right"), ("She is taller than her brother.", "Ela é mais alta que o irmão.", "child", "right"),
    ("How long have you lived here?", "Há quanto tempo você mora aqui?", "child", "right"), ("He is good at drawing horses.", "Ele desenha bem cavalos.", "child", "right"), ("The meeting was put off until Monday.", "A reunião foi adiada para segunda.", "child", "right"),
    ("Turn off the light, please.", "Apague a luz, por favor.", "child", "right"), ("I would buy it if it were cheaper.", "Eu compraria se fosse mais barato.", "child", "right"), ("What time do you usually get up?", "A que horas você costuma acordar?", "child", "right"),
    ("The cat is under the table.", "O gato está em cima da mesa.", "child", "wrong"), ("I have two brothers.", "Eu tenho três irmãos.", "child", "wrong"), ("He pretends to be sleeping.", "Ele pretende estar dormindo.", "child", "wrong"),
    ("She bought a new dress yesterday.", "Ela comprou um vestido novo.", "child", "wrong"), ("Actually, I am tired.", "Atualmente estou cansado.", "child", "wrong"), ("We need more chairs.", "Nós precizamos de mais cadeiras.", "child", "wrong"),
    ("They did not come to the party.", "Eles vieram à festa.", "child", "wrong"), ("The library is closed today.", "A livraria está fechada hoje.", "child", "wrong"), ("My uncle is a lawyer.", "Meu tio é um médico.", "child", "wrong"),
]
ANSWERS = [f"{a} {b}" for a in ("child", "adult", "nobody") for b in ("right", "wrong")]


def read(model, listed, out, shard, shards):
    import litert_lm as lm

    lm.set_min_log_severity(lm.LogSeverity.ERROR)
    engine = lm.Engine(model, backend=lm.Backend.CPU(), max_num_tokens=4096)
    rows = [l.split("\t") for l in gzip.open(listed, "rt", encoding="utf8").read().splitlines()][shard::shards]
    items = [(e, p, False) for e, p in rows] + [(e, p, True) for e, p, _, _ in CONTROL]
    random.Random(shard).shuffle(items)
    ask = lambda e, p: f"English: {e}\nPortuguese: {p}"  # noqa: E731
    first = [m for e, p, a in EXAMPLES for m in ({"role": "user", "content": ask(e, p)}, {"role": "assistant", "content": f'"{a}"'})]
    form = lm.ResponseFormat.json({"type": "string", "enum": ANSWERS})
    res, t = [], time.time()
    for k in range(0, len(items), 35):
        with engine.create_conversation(
            system_message=RULES, messages=first, thinking_config=lm.ThinkingConfig(enable_thinking=False), max_output_tokens=12, sampler_config=lm.SamplerConfig(top_k=1, top_p=1.0, temperature=0.0, seed=1),
            constrained_decoding_config=lm.ConstrainedDecodingConfig(True, lm.LiteRtLmConstraintProviderType.LL_GUIDANCE),
        ) as c:
            for e, p, control in items[k:k + 35]:
                a = str(c.send_message(ask(e, p), response_format=form).contents).strip().strip('"')
                res.append((e, p, a if a in ANSWERS else "nobody wrong", control))
        if k % 350 == 0:
            print(len(res), "of", len(items), f"{(time.time() - t) / len(res):.2f} s each", flush=True)
    json.dump(res, open(out, "w", encoding="utf8"), ensure_ascii=False)


def merge(out, files):
    known = {e: (a, b) for e, _, a, b in CONTROL}
    rows, who, tr = {}, collections.Counter(), collections.Counter()
    missed = collections.Counter()
    for f in files:
        for e, p, a, control in json.load(open(f, encoding="utf8")):
            x, y = a.split()
            if control:
                g, h = known[e]
                who[g, x] += 1
                tr[h, y] += 1
                if g != "child" and x == "child" or h == "wrong" and y == "right" or g == "child" and x != "child":
                    missed[f"{e} | {p} => {a}, should be {g} {h}"] += 1
            else:
                rows[e] = (x, y)
    print("who may read it (true, answered):", dict(sorted(who.items())))
    print("translation (true, answered):", dict(sorted(tr.items())))
    for m, n in missed.most_common():
        print(f"  {n}/{len(files)} {m}")
    print(len(rows), "sentences:", dict(collections.Counter(" ".join(v) for v in rows.values())))
    open(out, "wb").write(gzip.compress("".join(f"{e}\t{a}\t{b}\n" for e, (a, b) in sorted(rows.items())).encode(), 9, mtime=0))
    rng = random.Random(2)
    for v in ANSWERS:
        s = [e for e, x in rows.items() if " ".join(x) == v]
        print("==", v, len(s))
        for e in rng.sample(s, min(14, len(s))):
            print("    ", e)


if __name__ == "__main__":
    if sys.argv[1] == "read":
        read(*sys.argv[2:5], int(sys.argv[5]), int(sys.argv[6]))
    else:
        merge(sys.argv[2], sys.argv[3:])
