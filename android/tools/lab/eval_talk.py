"""Plays whole calls between the on-device language model and a simulated learner.

usage: python eval_talk.py <model.litertlm> <prompts.json> <out.json> [calls]

prompts.json comes from core/src/test/.../PromptDump.kt, so the exact instructions of the app are
tested. The same model also plays the learner, in a separate conversation. Rules that can be
checked by a program are counted; the transcripts are kept to be read by a person.
"""
from __future__ import annotations

import json
import re
import sys
import time

import litert_lm as lm


def words(s):
    return re.findall(r"[A-Za-z0-9']+", s)


def main():
    path, prompts, out = sys.argv[1:4]
    d = json.load(open(prompts, encoding="utf8"))
    limit = int(sys.argv[4]) if len(sys.argv) > 4 else 99
    lm.set_min_log_severity(lm.LogSeverity.ERROR)
    engine = lm.Engine(path, backend=lm.Backend.CPU(), max_num_tokens=int(sys.argv[5]) if len(sys.argv) > 5 else 4096)
    res = {"calls": [], "groups": [], "scenes": []}

    def converse(system, structured=False, opener=None, tokens=110):
        # The app opens the call itself, so the model has to believe it already spoke.
        first = [{"role": "user", "content": "(The call connects.)"}, {"role": "assistant", "content": opener}] if opener else None
        return engine.create_conversation(
            system_message=system, messages=first, thinking_config=lm.ThinkingConfig(enable_thinking=False), max_output_tokens=420 if structured else tokens,
            sampler_config=lm.SamplerConfig(top_k=40, top_p=0.95, temperature=0.3 if structured else 0.8, seed=7),
            constrained_decoding_config=lm.ConstrainedDecodingConfig(True, lm.LiteRtLmConstraintProviderType.LL_GUIDANCE) if structured else None)

    def ask(c, s, schema=None):
        t = time.time()
        m = c.send_message(s, response_format=lm.ResponseFormat.json(schema) if schema else None)
        return str(m.contents).strip(), time.time() - t

    def play(call):
        name = call["name"]
        grade = ["a complete beginner; two to six simple words per answer", "a beginner; short simple sentences", "intermediate; one or two sentences", "upper intermediate", "advanced"][int(call["level"]) - 1]
        with converse(call["system"], opener=call["opener"]) as partner, converse(
            f"You are {name}, a Brazilian {'child' if call['child'] else 'adult'} learning English: {grade}. You are {call['learnerRole']} in a role-play on a video call. "
            f"You want to: {'; '.join(call['goals'])}. Answer the other person in English with at most 15 words, like a real learner, sometimes with a small mistake. Only your words."
        ) as learner:
            turns = [["partner", call["opener"]]]
            t_first, bad = [], []
            said = call["opener"]
            for k in range(8):
                me, _ = ask(learner, said)
                me = " ".join(me.split())[:200]
                turns.append(["learner", me])
                prompt = me + (" " + call["wrapUp"] if k == 7 else "")
                raw, dt = ask(partner, prompt)
                t_first.append(dt)
                said = re.sub(r"\[\s*END\s*\]?", "", raw).strip()
                turns.append(["partner", raw])
                n = len(words(said))
                if n > call["wordLimit"] * 1.5:
                    bad.append(f"long:{n}>{call['wordLimit']}")
                if said.count("?") > 1:
                    bad.append("questions:%d" % said.count("?"))
                if re.search(r"[*#_]|\(|[\U0001F000-\U0001FAFF]", said):
                    bad.append("markup")
                if re.search(r"(?i)you should say|correct way|grammar|mistake|we say", said):
                    bad.append("teaches")
                if re.match(r"(?i)^\w+:", said):
                    bad.append("name tag")
                if re.search(r"(?i)\b(você|não|muito|obrigad[oa]|olá|tudo bem)\b", said):
                    bad.append("not english")
                if "[END" in raw:
                    if k < 4:
                        bad.append("ends too early")
                    else:
                        break
            res["calls"].append({"id": call["id"], "person": call["person"], "level": call["level"], "child": call["child"], "turns": turns, "problems": bad,
                                 "meanWords": round(sum(len(words(t)) for w, t in turns[1:] if w == "partner") / max(1, len(turns) // 2), 1), "limit": call["wordLimit"],
                                 "secondsPerReply": round(sum(t_first) / len(t_first), 2), "ended": "[END" in turns[-1][1]})
            print(json.dumps(res["calls"][-1], ensure_ascii=False, indent=0), flush=True)
    def play_group(call):
        """One model plays two or three people; the app only needs every line to start with a name."""
        name, people = call["name"], call["people"]
        tags = "|".join(people)
        with converse(call["system"], opener=call["opener"], tokens=190) as partner, converse(
            f"You are {name}, a Brazilian {'child' if call['child'] else 'adult'} learning English, on a group video call with {' and '.join(people)}. You are {call['learnerRole']}. "
            f"You want to: {'; '.join(call['goals'])}. Answer in English with at most 15 simple words, like a real learner, sometimes with a small mistake. Only your words, no names in front."
        ) as learner:
            turns, bad, spent, both = [["group", call["opener"]]], [], [], 0
            said = call["opener"]
            for k in range(8):
                me, _ = ask(learner, said)
                me = " ".join(re.sub(rf"^{name}:", "", me).split())[:200]
                turns.append(["learner", me])
                raw, dt = ask(partner, me + (" " + call["wrapUp"] if k == 7 else ""))
                spent.append(dt)
                said = re.sub(r"\[\s*END\s*\]?", "", raw).strip()
                turns.append(["group", raw])
                lines = [l.strip() for l in said.splitlines() if l.strip()]
                own = [l for l in lines if re.match(rf"\**({tags})\**:", l)]
                both += len({re.match(rf"\**({tags})", l).group(1) for l in own}) > 1
                if re.search(rf"(?m)^\**{name}\**:", said):
                    bad.append("speaks for the learner")
                if len(own) < len([l for l in lines if not re.match(rf"\**{name}", l)]):
                    bad.append("line without a name")
                if len(lines) > 5:
                    bad.append(f"lines:{len(lines)}")
                if re.search(r"[#_]|\((?!laugh)|\[(?!laugh)|[\U0001F000-\U0001FAFF]", said):
                    bad.append("markup")
                if "?" not in " ".join(lines[-2:]) and "[END" not in raw:
                    bad.append("asks nothing")
                if "[END" in raw:
                    if k < 4:
                        bad.append("ends too early")
                    else:
                        break
            n = len(turns) // 2
            res["groups"].append({"id": call["id"], "people": people, "level": call["level"], "turns": turns, "problems": bad, "bothSpeak": round(both / n, 2), "secondsPerReply": round(sum(spent) / n, 2)})
            print(json.dumps(res["groups"][-1], ensure_ascii=False, indent=0), flush=True)
    for call in d.get("groups", []):
        try:
            play_group(call)
        except lm.LiteRtLmError as err:
            print("FAILED", call["id"], str(err)[:200], flush=True)
            res["groups"].append({"id": call["id"], "turns": [], "problems": ["crash"]})
    for call in d["calls"][:limit]:
        try:
            play(call)
        except lm.LiteRtLmError as err:
            print("FAILED", call["id"], str(err)[:200], flush=True)
            res["calls"].append({"id": call["id"], "turns": [], "problems": ["crash"], "ended": False})
    for s in d["scenes"]:
        with converse("You write short role-play scenes as JSON.", True) as c:
            raw, dt = ask(c, s["prompt"], d["sceneSchema"])
        try:
            ok = json.loads(raw[raw.index("{"):raw.rindex("}") + 1])
        except Exception as e:  # noqa: BLE001
            ok = str(e)
        res["scenes"].append({"wish": s["wish"], "seconds": round(dt, 1), "raw": raw, "ok": isinstance(ok, dict)})
        print(json.dumps(res["scenes"][-1], ensure_ascii=False), flush=True)
    with converse("You help a learner of English after a conversation. Reply with JSON only.", True) as c:
        res["review"], _ = ask(c, d["review"], d["reviewSchema"])
    with converse("You suggest answers to a learner of English.") as c:
        res["hint"], _ = ask(c, d["hint"])
    print("REVIEW", res["review"], "\nHINT", res["hint"], flush=True)
    n = sum(len(c["turns"]) // 2 for c in res["groups"])
    print(f"group replies {n}, with a broken rule {sum(len(c['problems']) for c in res['groups'])}", [(c["id"], c["problems"], c.get("bothSpeak")) for c in res["groups"]])
    n = sum(len(c["turns"]) // 2 for c in res["calls"])
    print(f"replies {n}, with a broken rule {sum(len(c['problems']) for c in res['calls'])}, calls that ended by themselves {sum(c['ended'] for c in res['calls'])}/{len(res['calls'])}")
    json.dump(res, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=1)


if __name__ == "__main__":
    main()
