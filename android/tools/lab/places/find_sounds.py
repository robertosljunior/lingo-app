"""Finds everyday sounds with a free licence among the 51,197 clips of FSD50K.

usage: python find_sounds.py <folder with FSD50K metadata and labels> <work folder> <out.json> [kinds, by commas]

Titles lie and nobody can listen to thousands of clips, so a model that knows both sounds and words
(CLAP) says how much each clip sounds like its description, against the descriptions of all the other
kinds. Then come plain measurements: a clip that is clipped, buried in hiss or, for things that are
not people, that has somebody talking in it, is left out. Two clips of a kind never come from the
same uploader. Only CC0 and CC BY are considered.
"""
from __future__ import annotations

import concurrent.futures as cf
import csv
import json
import os
import re
import sys
import urllib.request

import numpy as np

HF = "https://huggingface.co/datasets/Fhrozen/FSD50k/resolve/main/clips"
# kind: (labels, any is enough; words in the title, tags or description; how it should sound; how many; shortest and longest, in seconds)
KINDS = {
    "dog": ("Bark", "", "a dog barking outside", 4, .4, 6),
    "cat": ("Meow", "", "a cat meowing", 2, .4, 4),
    "birds": ("Chirp_and_tweet Bird_vocalization_and_bird_call_and_bird_song", "", "birds singing in the trees", 5, 2, 15),
    "kids": ("Child_speech_and_kid_speaking Children Cheering Screaming", "play|yard|school|children|kids", "children playing and shouting in the distance", 4, 3, 30),
    "laugh_group": ("Laughter", "group|crowd|friends|people|audience|party", "a group of people laughing together", 5, 1, 10),
    "laugh_woman": ("Laughter Giggle Chuckle_and_chortle", "woman|female|girl|lady|she|her", "a woman laughing", 7, .5, 6),
    "laugh_man": ("Laughter Giggle Chuckle_and_chortle", r"\bman\b|\bmale\b|\bguy\b|\bhis\b|\bhe\b|\bmen\b|my own|\bme\b", "a man laughing", 6, .5, 6),
    "laugh_child": ("Laughter Giggle Chuckle_and_chortle", "child|kid|daughter|son\\b|boy|girl|year.old|niece|nephew", "a child laughing and giggling", 7, .5, 6),
    "typing": ("Computer_keyboard Typing", "", "typing on a computer keyboard", 3, 3, 20),
    "phone": ("Telephone Ringtone", "ring|office", "a telephone ringing in an office", 3, 1.5, 12),
    "printer": ("Printer", "", "an office printer printing a page", 2, 3, 20),
    "door": ("Door Slam", "", "a door opening and closing", 3, .5, 5),
    "steps": ("Walk_and_footsteps", "", "footsteps of somebody walking by on a hard floor", 4, 2, 15),
    "dishes": ("Dishes_and_pots_and_pans Cutlery_and_silverware", "", "plates and cutlery clinking in a restaurant", 6, .4, 8),
    "glass": ("Chink_and_clink", "", "glasses clinking", 3, .3, 3),
    "coffee": ("", "espresso|coffee.?machine|cappuccino|coffee.?maker", "an espresso machine making coffee", 3, 3, 30),
    "microwave": ("Microwave_oven", "", "the beep of a microwave oven", 2, .4, 8),
    "tap": ("Water_tap_and_faucet Sink_(filling_or_washing)", "", "water running from a kitchen tap", 2, 3, 12),
    "frying": ("Frying_(food)", "", "food frying in a pan", 2, 4, 30),
    "clock": ("Tick-tock", "", "a clock ticking on the wall", 1, 4, 20),
    "doorbell": ("Doorbell", "", "a doorbell ringing", 2, .5, 5),
    "bag": ("Crumpling_and_crinkling", "bag|plastic", "a plastic shopping bag rustling", 3, .5, 6),
    "coins": ("Coin_(dropping)", "", "coins dropping on a counter", 2, .3, 4),
    "till": ("", "cash.?register|checkout|till\\b", "a cash register opening in a shop", 3, .5, 8),
    "trolley": ("", "shopping.?cart|trolley|luggage|suitcase|wheels", "a trolley with small wheels rolling on the floor", 3, 1.5, 15),
    "car": ("Car_passing_by", "", "a car passing by on the street", 5, 2, 14),
    "horn": ("Vehicle_horn_and_car_horn_and_honking", "", "a car horn honking in the street", 4, .3, 4),
    "bus": ("Bus", "", "a bus stopping and leaving", 2, 4, 25),
    "siren": ("Siren", "", "the siren of an ambulance far away", 2, 5, 30),
    "bikebell": ("Bicycle_bell", "", "the bell of a bicycle", 2, .4, 4),
    "motorbike": ("Motorcycle", "", "a motorcycle passing by", 2, 3, 15),
    "ball": ("", "basketball|bouncing ball|ball bounc", "a basketball bouncing on a gym floor", 3, 1, 20),
    "weights": ("", "weight|dumbbell|barbell|\\bgym\\b|metal plate", "heavy metal weights clanking in a gym", 3, .4, 8),
    "treadmill": ("", "treadmill|running machine|exercise bike", "somebody running on a treadmill", 2, 4, 30),
    "whistle": ("", "whistle", "a coach blowing a whistle", 2, .3, 3),
    "plane": ("Fixed-wing_aircraft_and_airplane Aircraft", "", "an aeroplane taking off far away", 3, 6, 30),
    "train": ("Train Subway_and_metro_and_underground", "", "a train arriving at a station", 3, 6, 30),
    "cheer": ("Cheering Applause", "", "people cheering and clapping", 4, 2, 12),
    "schoolbell": ("", "school.?bell|bell.{0,20}school|class.?bell", "the bell of a school ringing", 2, 1, 10),
    "chair": ("", "\\bchair", "a chair scraping on the floor", 3, .4, 4),
    "paper": ("", "\\bpage|\\bpaper|\\bbook", "turning the pages of a book", 2, .5, 6),
    "cough": ("Cough", "", "somebody coughing", 2, .4, 3),
    "baby": ("Crying_and_sobbing", "baby|toddler|infant", "a baby crying", 1, 2, 12),
    "rain": ("Rain Raindrop", "", "rain falling outside the window", 2, 15, 31),
    "waves": ("Waves_and_surf", "", "waves breaking on a beach", 2, 15, 31),
    "bed_cabin": ("", "cabin|airplane|aeroplane|in flight|inflight", "the inside of an aeroplane during a flight", 2, 15, 31),
    "bed_airport": ("", "airport|terminal", "the inside of a busy airport terminal full of people", 3, 12, 31),
    "bed_school": ("", "school|classroom|children|kids", "many children talking in a school corridor", 4, 10, 31),
    "bed_shop": ("", "supermarket|grocery|\\bstore\\b|\\bshop\\b|\\bmall\\b|market|shopping", "the inside of a busy supermarket", 4, 12, 31),
    "bed_gym": ("", "\\bgym|fitness|sports hall|swimming pool|basketball", "the inside of a gym where people are training", 3, 10, 31),
    "bed_cafe": ("Chatter Conversation", "", "many people talking in a busy cafe", 5, 15, 31),
    "bed_fire": ("Fire Crackle", "fire", "a fire crackling in a fireplace", 2, 10, 31),
    "bed_crowd": ("Crowd Cheering", "stadium|football|soccer|match|game|arena", "the crowd of a football stadium", 3, 10, 31),
    "crickets": ("Cricket", "", "crickets singing at night", 3, 3, 31),
    "seagull": ("Gull_and_seagull", "", "seagulls crying near the sea", 3, .8, 12),
    "owl": ("Bird Wild_animals", "\\bowl", "an owl hooting at night", 2, .8, 12),
    "creak": ("", "creak", "the old wood of a ship creaking", 3, .6, 8),
    "bed_hall": ("", "\\bhall\\b|lobby|museum|library|corridor", "the quiet hall of a big building with a few people", 3, 15, 31),
}
PEOPLE = {"kids", "laugh_group", "laugh_woman", "laugh_man", "laugh_child", "cheer", "cough", "baby"}
OTHERS = ["music", "a person speaking close to the microphone", "loud distorted noise", "wind blowing into a microphone", "silence with hiss", "a synthesizer", "singing"]
AVOID = re.compile(r"horror|scary|evil|demon|creepy|zombie|monster|gun|kill|death|sex|orgasm|moan|drunk|fuck|shit|fart|burp|vocoder|reverse|distort|glitch|synth|8.?bit|robot|dubstep|remix", re.I)


def pool(folder):
    info, labels = {}, {}
    for s in ("dev", "eval"):
        for k, v in json.load(open(os.path.join(folder, f"{s}_clips_info_FSD50K.json"), encoding="utf8")).items():
            if "publicdomain/zero" in v["license"] or re.search(r"licenses/by/", v["license"]):
                info[k] = dict(v, set=s)
        for r in csv.DictReader(open(os.path.join(folder, f"{s}.csv"), encoding="utf8")):
            labels[r["fname"]] = set(r["labels"].split(","))
    return info, labels


def sizes(paths):
    out = {}
    for i in range(0, len(paths), 500):
        q = urllib.request.Request("https://huggingface.co/api/datasets/Fhrozen/FSD50k/paths-info/main", json.dumps({"paths": paths[i:i + 500]}).encode(), {"Content-Type": "application/json"})
        for r in json.load(urllib.request.urlopen(q, timeout=120)):
            out[r["path"]] = r["size"]
    return out


def fetch(job):
    url, path = job
    if not os.path.exists(path):
        for t in range(4):
            try:
                urllib.request.urlretrieve(url, path + ".part")
                os.replace(path + ".part", path)
                break
            except OSError:
                if t == 3:
                    return False
    return True


def main():
    folder, work, out = sys.argv[1:4]
    asked = sys.argv[4].split(",") if len(sys.argv) > 4 else list(KINDS)
    os.makedirs(work, exist_ok=True)
    info, labels = pool(folder)
    text = {k: (v["title"] + " " + " ".join(v["tags"]) + " " + v["description"]).lower() for k, v in info.items()}
    wanted = {}
    for kind in asked:
        labs, words, _, n, lo, hi = KINDS[kind]
        labs = set(labs.split())
        # Titles say more than long descriptions, which may talk about something else.
        fits = [k for k in info if k in labels and (not labs or labels[k] & labs) and (not words or re.search(words, text[k])) and not AVOID.search(info[k]["title"] + " " + " ".join(info[k]["tags"]))]
        fits.sort(key=lambda k: (-(3 * bool(words and re.search(words, info[k]["title"].lower())) + 2 * bool(words and re.search(words, " ".join(info[k]["tags"]).lower())) - .5 * len(labels[k] - labs) * bool(labs)), int(k) * 7919 % 10007))
        wanted[kind] = fits[:260]
    size = sizes(sorted({f"clips/{info[k]['set']}/{k}.wav" for f in wanted.values() for k in f}))
    jobs = {}
    for kind, f in wanted.items():
        _, _, _, _, lo, hi = KINDS[kind]
        keep = [k for k in f if lo <= size.get(f"clips/{info[k]['set']}/{k}.wav", 0) / 88200 <= hi][:45]
        wanted[kind] = keep
        for k in keep:
            jobs[k] = (f"{HF}/{info[k]['set']}/{k}.wav", os.path.join(work, k + ".wav"))
    print(len(jobs), "clips to listen to", flush=True)
    with cf.ThreadPoolExecutor(12) as ex:
        ok = dict(zip(jobs, ex.map(fetch, jobs.values())))
    print(sum(ok.values()), "downloaded", flush=True)

    import sherpa_onnx as so
    import soundfile as sf
    import torch
    from scipy.signal import resample_poly
    from transformers import ClapModel, ClapProcessor

    name = "laion/larger_clap_general"
    model, proc = ClapModel.from_pretrained(name).eval(), ClapProcessor.from_pretrained(name)
    texts = [k[2] for k in KINDS.values()] + OTHERS

    def vec(o):
        o = getattr(o, "pooler_output", o)
        return torch.nn.functional.normalize(o, dim=-1)

    with torch.no_grad():
        t = vec(model.get_text_features(**proc(text=["This is a sound of " + x for x in texts], return_tensors="pt", padding=True)))
    vad_file = os.environ.get("SILERO", "android/app/src/main/assets/silero_vad.int8.onnx")
    sound, seen = {}, {}
    for n, (k, fine) in enumerate(ok.items()):
        if not fine:
            continue
        x, r = sf.read(os.path.join(work, k + ".wav"), dtype="float32")
        x = x if x.ndim == 1 else x.mean(1)
        if len(x) < r * .25 or np.abs(x).max() < 1e-3:
            continue
        y = resample_poly(x, 160, 147) if r == 44100 else resample_poly(x, 48000, r)
        with torch.no_grad():
            f = proc(audio=[y.astype(np.float32)], sampling_rate=48000, return_tensors="pt")
            seen[k] = torch.softmax(vec(model.get_audio_features(**f)) @ t.T * 30, -1)[0].numpy()
        fr = max(1, int(r * .02))
        e = 10 * np.log10(np.square(x[:len(x) // fr * fr]).reshape(-1, fr).mean(1) + 1e-10)
        z = resample_poly(x, 160, 441).astype(np.float32) if r == 44100 else resample_poly(x, 16000, r).astype(np.float32)
        v = so.VoiceActivityDetector(so.VadModelConfig(silero_vad=so.SileroVadModelConfig(model=vad_file, threshold=.6, min_speech_duration=.2), sample_rate=16000), buffer_size_in_seconds=60)
        for i in range(0, len(z) - 512, 512):
            v.accept_waveform(z[i:i + 512])
        v.flush()
        talk = 0
        while not v.empty():
            talk += len(v.front.samples)
            v.pop()
        sound[k] = {"seconds": round(len(x) / r, 2), "peak": round(float(np.abs(x).max()), 3), "clipped": round(float((np.abs(x) > .985).mean()), 5), "quiet": round(float(np.percentile(e, 8) - np.percentile(e, 97)), 1), "talk": round(talk / max(1, len(z)), 2)}
        if n % 200 == 0:
            print(n, "heard", flush=True)
    result, kinds = {}, list(KINDS)
    for i, kind in enumerate(kinds):
        if kind not in asked:
            continue
        bed = kind.startswith("bed_") or kind in ("rain", "waves")
        rows = []
        for k in wanted[kind]:
            if k not in seen:
                continue
            s = sound[k]
            p = float(seen[k][i]) + (float(seen[k][kinds.index("laugh_group")]) * .3 if kind.startswith("laugh_") and kind != "laugh_group" else 0)
            bad = s["clipped"] > .0015 or (kind not in PEOPLE and not bed and s["talk"] > .12) or (not bed and kind not in ("tap", "frying", "treadmill", "typing", "printer", "coffee", "plane", "train", "bus", "car", "motorbike", "kids", "laugh_group", "cheer") and s["quiet"] > -22)
            rows.append((p - (.6 if bad else 0) + (.05 if "zero" in info[k]["license"] else 0), k, p, bad))
        rows.sort(reverse=True)
        chosen, by = [], set()
        for score, k, p, bad in rows:
            if bad or p < .1 or info[k]["uploader"] in by:
                continue
            by.add(info[k]["uploader"])
            chosen.append({"id": k, "set": info[k]["set"], "p": round(p, 3), "title": info[k]["title"], "by": info[k]["uploader"], "licence": "CC0" if "zero" in info[k]["license"] else "CC BY 3.0", **sound[k]})
            if len(chosen) >= KINDS[kind][3] * 2:
                break
        result[kind] = chosen
        print(f"== {kind}: {len(rows)} heard; " + " | ".join(f"{c['id']} {c['p']:.2f} {c['seconds']}s {c['title'][:34]}" for c in chosen[:KINDS[kind][3]]), flush=True)
    json.dump(result, open(out, "w", encoding="utf8"), indent=1, ensure_ascii=False)


if __name__ == "__main__":
    main()
