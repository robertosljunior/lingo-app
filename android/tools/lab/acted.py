"""The same invented person in other moods (P3-08). For a machine with a graphics card, except where it says otherwise.

usage: python acted.py make <refs> <out>                      a large voice acts as Grace and as Marcus, many tries for each mood
       python acted.py judge <folder> <nets> <refs>           is it still that person, are the words whole, what does it convey? writes judged.json there
       python acted.py choose <folder> <chosen>               the best tries of each mood, as recordings to speak from
       python acted.py speak <chosen> <nets> <refs> <out>     the voice that is on the phone begins from each of them, and says lines it has never said (processor only)
       python acted.py table <folder>                         what became of it

Pocket TTS, which Grace and Marcus speak with on the phone, copies the way of speaking of the recording it begins from. The public recording
of each of them has one mood only. Chatterbox (Resemble AI, MIT) is far too large for a phone, but it can act in a voice it has heard: here it
makes the recordings that are missing, once, in the laboratory. Nobody real is recorded or imitated: Grace and Marcus of the app come from two
readers of the CSTR VCTK Corpus (CC BY 4.0) who gave their voices for this, and nothing of any learner or family comes near this file.
Chatterbox writes an inaudible mark into everything it says, and it stays in.

The networks that measure (who is it, what does it convey, how natural) are only a sieve. Whether somebody sounds glad is for people to say.
"""
from __future__ import annotations

import collections
import glob
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
PEOPLE = ("grace", "marcus")

# Words that bring the mood with them, two for each. Written for this, and used nowhere else.
MOODS = {
    "plain": ["We usually open at nine, and we close a little after six. On Fridays there's music, so people stay longer. It's a quiet street, with a park at the end.",
              "The kitchen is on the left, next to the stairs. There are two keys for the front door, and the small one is for the garden. You can leave them on the table."],
    "welcome": ["Hey, there you are! It's so good to see you. Come in, sit down, and tell me everything. I've been looking forward to this all week, I really have.",
                "Hi! Oh, I'm so glad you called. I was just thinking about you. How have you been? Come on, get comfortable, we have all the time in the world."],
    "pleased": ["Yes, I like that. That's a really good idea, you know? It's simple, it's quick, and everybody can help. Good call. Let's do it.",
                "Oh, nice. That's exactly what we needed. You thought of everything, even the rain. I'm really happy with this. Well done, all of you."],
    "joy": ["Oh my goodness, you did it! You really did it! I'm so happy for you! This is the best news of the whole week. We have to celebrate!",
            "Yes! Yes! We won! Did you see that? Oh, I can't stop smiling! Come here, everybody, come here! This is amazing!"],
    "surprised": ["Wait, what? No way! Are you serious? I can't believe it! When did that happen? Wow, I really did not see that coming.",
                  "Oh! You scared me! What are you doing here? I thought you were in Canada! Oh my, look at you! Since when are you back?"],
    "doubt": ["Hmm, I'm not so sure. Do you really think that will work? I mean, maybe, but what about the weekend? Something doesn't feel right to me.",
              "Well, I don't know. It could be fine. Or it could be a mess. Has anybody asked the neighbours? Hmm. I'd like to think about it a little more."],
    "support": ["Hey, it's okay. Take your time, there's no rush at all. These things happen to everybody. I'm right here, and we'll find a way together.",
                "Oh, I'm so sorry. That must have been hard. You don't have to explain anything. Just breathe, and tell me when you're ready. I'm listening."],
    "objects": ["I see your point, I do. But I'm worried about the money. We've tried something like this before, and it didn't end well. I can't agree to that.",
                "I understand why you want it, but no, I don't think it's right. People will be disappointed. Let's look for something better, please."],
    "firm": ["No. Let's stop for a second. I've asked twice now, and I still don't have an answer. Be direct with me. Do we go ahead, or not?",
             "Listen. We have ten minutes left, and nothing is decided. I need a clear answer from you, and I need it now. Yes or no?"],
}

# The marks of Chatterbox Turbo that may help; its own list of words has them.
MARKS = {"welcome": "[happy]", "pleased": "[happy]", "joy": "[happy]", "surprised": "[surprised]", "firm": "[angry]"}

# What it should convey against the plain way of the same person, by the network that hears arousal, dominance and valence.
WANTED = {"welcome": (.3, 0, 1), "pleased": (.2, 0, 1), "joy": (1, .3, 1), "surprised": (1, 0, .2), "doubt": (-.5, -.7, -.5), "support": (-1, -.6, .1), "objects": (0, .2, -1), "firm": (.5, 1, -.8), "plain": (0, 0, 0)}

# Said by the voice of the phone. None of them brings a mood of its own.
LINES = ["The shop on the corner opens at nine.", "We can take the train and walk from there.", "Let's start with one store and see what happens.", "You told me about it last week.", "I think the small one is enough for now.",
         "There are two people waiting outside.", "He didn't bring the keys.", "What about the weekend?", "That's what she said on the phone.", "They want to know before Friday.", "Can't we just ask them?", "It costs thirteen dollars, not thirty."]


def save(folder, name, x, rate):
    import soundfile as sf
    x = np.asarray(x, np.float32)
    loud = np.abs(x) > .01
    if loud.any():
        a, b = np.argmax(loud), len(x) - np.argmax(loud[::-1])
        x = x[max(0, a - rate // 20):b + rate // 10]
    x = x / max(1e-4, np.sqrt(np.mean(x ** 2))) * .08
    sf.write(os.path.join(folder, name), np.clip(x / max(1.0, np.abs(x).max() / .95), -1, 1), rate, subtype="PCM_16")
    return len(x) / rate


def make(refs, out):
    import torch
    # With a newer numpy than its makers had, a recording and its spectrum arrive in double precision and fit nothing else.
    for name in ("from_numpy", "as_tensor", "tensor"):
        setattr(torch, name, lambda a, *r, _as=getattr(torch, name), **k: _as(a.astype(np.float32) if isinstance(a, np.ndarray) and a.dtype == np.float64 else a, *r, **k))
    os.makedirs(out, exist_ok=True)
    path = os.path.join(out, "clips.json")
    clips = json.load(open(path)) if os.path.exists(path) else []
    have = {c["file"] for c in clips}

    def run(model, arm, seeds, way, marked):
        for who in PEOPLE:
            ref = os.path.join(refs, who + ".wav")
            for mood, texts in MOODS.items():
                if marked and mood not in MARKS:
                    continue
                for k, text in enumerate(texts):
                    for seed in range(seeds):
                        name = f"{who}--{mood}--{arm}--{k}-{seed}.flac"
                        if name in have:
                            continue
                        torch.manual_seed(100 * k + seed + 1)
                        t = time.time()
                        x = model.generate((MARKS[mood] + " " if marked else "") + text, audio_prompt_path=ref, **way)
                        long = save(out, name, x.squeeze().float().cpu().numpy(), model.sr)
                        clips.append({"who": who, "mood": mood, "arm": arm, "text": text, "file": name, "seconds": round(long, 2), "made": round(time.time() - t, 2)})
                json.dump(clips, open(path, "w"), indent=0)
        print(arm, "done", len(clips), flush=True)

    from chatterbox.tts_turbo import ChatterboxTurboTTS
    m = ChatterboxTurboTTS.from_pretrained(device="cuda")
    run(m, "turbo", 4, {}, False)
    run(m, "turbo-marked", 4, {}, True)
    del m
    torch.cuda.empty_cache()
    from chatterbox.tts import ChatterboxTTS
    m = ChatterboxTTS.from_pretrained(device="cuda")
    for more, hold in ((.5, .5), (.8, .3), (1.2, .3)):
        run(m, f"acting-{more}", 2, {"exaggeration": more, "cfg_weight": hold}, False)


class Feeling:
    """Arousal, dominance and valence, 0 to 1, by a network of audEERING (CC BY-NC-SA): it measures here and goes nowhere else."""

    def __init__(self):
        import torch
        from torch import nn
        from transformers import Wav2Vec2Model, Wav2Vec2PreTrainedModel, Wav2Vec2FeatureExtractor

        class Head(nn.Module):
            def __init__(self, c):
                super().__init__()
                self.dense, self.dropout, self.out_proj = nn.Linear(c.hidden_size, c.hidden_size), nn.Dropout(c.final_dropout), nn.Linear(c.hidden_size, c.num_labels)

            def forward(self, x):
                return self.out_proj(self.dropout(torch.tanh(self.dense(self.dropout(x)))))

        class Net(Wav2Vec2PreTrainedModel):
            all_tied_weights_keys = {}

            def __init__(self, c):
                super().__init__(c)
                self.wav2vec2, self.classifier = Wav2Vec2Model(c), Head(c)
                self.post_init()

            def forward(self, x):
                return self.classifier(self.wav2vec2(x)[0].mean(1))
        name = "audeering/wav2vec2-large-robust-12-ft-emotion-msp-dim"
        self.torch, self.dev = torch, "cuda" if torch.cuda.is_available() else "cpu"
        self.front, self.net = Wav2Vec2FeatureExtractor.from_pretrained(name), Net.from_pretrained(name).to(self.dev).eval()

    def __call__(self, y):
        with self.torch.no_grad():
            x = self.front(y, sampling_rate=16000, return_tensors="pt").input_values.to(self.dev)
            return [round(float(v), 4) for v in self.net(x)[0].cpu()]


def judge(folder, nets, refs):
    import sherpa_onnx as so
    import soundfile as sf
    import torch
    from scipy.signal import resample_poly

    import prosody
    from voice_audit import edit, norm, pauses
    g = lambda p: sorted(glob.glob(os.path.join(nets, p), recursive=True))[0]  # noqa: E731
    ear = os.path.dirname(g("**/joiner*"))
    e = lambda p: glob.glob(os.path.join(ear, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=e("encoder*"), decoder=e("decoder*"), joiner=e("joiner*"), tokens=e("tokens.txt"), num_threads=2, model_type="nemo_transducer")
    voice = so.SpeakerEmbeddingExtractor(so.SpeakerEmbeddingExtractorConfig(model=g("**/wespeaker*.onnx"), num_threads=2))
    mos = torch.hub.load("tarepan/SpeechMOS:v1.2.0", "utmos22_strong", trust_repo=True, skip_validation=True)
    feeling = Feeling()

    def read(path):
        x, rate = sf.read(path)
        x = x if x.ndim == 1 else x.mean(1)
        y = resample_poly(x, 16000 // np.gcd(16000, rate), rate // np.gcd(16000, rate)).astype(np.float32)
        return y / max(1e-3, np.abs(y).max()) * .8

    def print_of(y):
        s = voice.create_stream()
        s.accept_waveform(16000, y)
        s.input_finished()
        v = np.array(voice.compute(s))
        return v / np.linalg.norm(v)
    who = {w: print_of(read(os.path.join(refs, w + ".wav"))) for w in PEOPLE}
    print("Grace and Marcus against each other", round(float(who["grace"] @ who["marcus"]), 3), flush=True)
    path = os.path.join(folder, "judged.json")
    done = {c["file"]: c for c in json.load(open(path))} if os.path.exists(path) else {}
    out = []
    for i, c in enumerate(json.load(open(os.path.join(folder, "clips.json")))):
        if c["file"] in done:
            out.append(done[c["file"]])
            continue
        y = read(os.path.join(folder, c["file"]))
        v = print_of(y)
        c["same"] = round(float(v @ who[c["who"]]), 3)
        with torch.no_grad():
            c["natural"] = round(float(mos(torch.from_numpy(y)[None], 16000)[0]), 3)
        s = asr.create_stream()
        s.accept_waveform(16000, y)
        asr.decode_stream(s)
        c["heard"], c["words"] = s.result.text, len(norm(c["text"]))
        c["wrong"] = edit(norm(c["text"]), norm(c["heard"]))
        c["conveys"] = feeling(y)
        h = prosody.track(y)[0]
        h = h[h > 0]
        c["hz"] = round(float(np.median(h)), 1) if len(h) > 10 else None
        c["melody"] = round(float(np.std(12 * np.log2(h / np.median(h)))), 2) if len(h) > 10 else None
        c["pauses"], c["seconds"] = pauses(y.astype(np.float64), 16000)
        out.append(c)
        if i % 40 == 39:
            json.dump(out, open(path, "w"), indent=0)
            print(i + 1, flush=True)
    json.dump(out, open(path, "w"), indent=0)
    print(len(out), "judged")


def plain(rows):
    """How the plain way of each person measures, for each way of making it."""
    by = collections.defaultdict(list)
    for c in rows:
        if c["mood"] == "plain":
            by[c["who"]].append(c)
    return {w: {"conveys": np.mean([c["conveys"] for c in r], 0), "same": float(np.median([c["same"] for c in r])), "natural": float(np.median([c["natural"] for c in r]))} for w, r in by.items()}


def worth(c, base):
    """How far it goes to where it should, and None when it is somebody else, loses words or sounds broken."""
    b = base[c["who"]]
    if c["wrong"] / max(1, c["words"]) > .05 or c["same"] < b["same"] - .10 or c["natural"] < b["natural"] - .5:
        return None
    way = np.array(WANTED[c["mood"]], float)
    return 0.0 if not way.any() else float((np.array(c["conveys"]) - b["conveys"]) @ way / np.linalg.norm(way))


def choose(folder, chosen):
    import shutil
    rows = json.load(open(os.path.join(folder, "judged.json")))
    base = plain(rows)
    os.makedirs(chosen, exist_ok=True)
    keep = []
    for who in PEOPLE:
        for mood in MOODS:
            r = [(worth(c, base), c) for c in rows if c["who"] == who and c["mood"] == mood]
            good = sorted([x for x in r if x[0] is not None], key=lambda x: (-x[0] if mood != "plain" else -x[1]["same"]))
            print(f"{who:7s} {mood:10s} {len(good):2d} of {len(r)} stay that person with whole words; best {[(round(w, 3), c['arm'], c['same'], c['natural']) for w, c in good[:3]]}")
            # Two for each mood, not of the same words: a voice that begins from two recordings says a line in two ways.
            seen = set()
            for w, c in good:
                if c["text"] not in seen and len(seen) < 2:
                    seen.add(c["text"])
                    shutil.copy(os.path.join(folder, c["file"]), os.path.join(chosen, f"{who}-{mood}-{len(seen)}.flac"))
                    keep.append({**c, "worth": round(w, 4), "as": f"{who}-{mood}-{len(seen)}.flac"})
    json.dump(keep, open(os.path.join(chosen, "chosen.json"), "w"), indent=0)


def speak(chosen, nets, refs, out):
    import sherpa_onnx as so
    import soundfile as sf

    import voice_rivals as V
    d = sorted(glob.glob(os.path.join(nets, "sherpa-onnx-pocket-tts-int8*")))[0]
    j = lambda n: glob.glob(os.path.join(d, n))[0]  # noqa: E731
    ear = os.path.join(nets, "encoder-whole.onnx")
    if not os.path.exists(ear):
        V.repair(j("encoder.onnx"), ear)
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=2, pocket=so.OfflineTtsPocketModelConfig(
        lm_flow=j("lm_flow*"), lm_main=j("lm_main*"), encoder=ear, decoder=j("decoder*"), text_conditioner=j("text_conditioner*"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")))))
    os.makedirs(out, exist_ok=True)
    clips = []
    froms = [(w, "plain", "recording", os.path.join(refs, w + ".wav")) for w in PEOPLE] + [(c["who"], c["mood"], c["as"], os.path.join(chosen, c["as"])) for c in json.load(open(os.path.join(chosen, "chosen.json")))]
    for who, mood, name, path in froms:
        x, rate = sf.read(path, dtype="float32")
        for i, text in enumerate(LINES):
            g = so.GenerationConfig()
            g.reference_audio, g.reference_sample_rate, g.speed = x, rate, 1.0
            t = time.time()
            a = tts.generate(text, g)
            f = f"{name.split('.')[0] if name != 'recording' else who + '-today'}--{i:02d}.flac"
            long = save(out, f, a.samples, a.sample_rate)
            clips.append({"who": who, "mood": mood, "arm": name, "text": text, "file": f, "seconds": round(long, 2), "made": round(time.time() - t, 2)})
        print(name, "spoke", flush=True)
        json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


def table(folder):
    rows = json.load(open(os.path.join(folder, "judged.json")))
    spoken = any(c["arm"] == "recording" for c in rows)
    base = plain([c for c in rows if c["arm"] == "recording"] if spoken else rows)
    print("| Quem | Humor | Gravação | Frases | A mesma pessoa | Naturalidade | Palavras erradas | Vai para onde devia | Agitação, domínio, prazer | Melodia | Tom, Hz | Segundos |\n|---|---|---|---|---|---|---|---|---|---|---|---|")
    by = collections.OrderedDict()
    for c in rows:
        by.setdefault((c["who"], c["mood"], c["arm"]), []).append(c)
    for (who, mood, arm), r in by.items():
        d = np.mean([c["conveys"] for c in r], 0) - base[who]["conveys"]
        way = np.array(WANTED[mood], float)
        # The same lines are said in every mood, so each one is compared with itself.
        print(f"| {who} | {mood} | {arm} | {len(r)} | {np.mean([c['same'] for c in r]):.2f} | {np.mean([c['natural'] for c in r]):.2f} | {sum(c['wrong'] for c in r)} de {sum(c['words'] for c in r)} | "
              f"{(d @ way / max(1e-9, np.linalg.norm(way))):+.3f} | {d[0]:+.2f} {d[1]:+.2f} {d[2]:+.2f} | {np.mean([c['melody'] or 0 for c in r]):.1f} | {np.mean([c['hz'] or 0 for c in r]):.0f} | {np.mean([c['seconds'] for c in r]):.1f} |")


if __name__ == "__main__":
    {"make": make, "judge": judge, "choose": choose, "speak": speak, "table": table}[sys.argv[1]](*sys.argv[2:])
