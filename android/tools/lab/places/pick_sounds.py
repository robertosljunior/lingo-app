"""Keeps what find_sounds.py found, minus what a person would not choose after reading the titles.

usage: python pick_sounds.py <out picked.json> <found.json files...>

A model hears a rocket and says whistle, or hears a laugh and misses the rude words in it. The list
below is short, written by hand, and is the reason picked.json lives in the repository.
"""
import json
import sys

NOT = {
    "277548": "a woman laughing and saying something rude", "161367": "a cry of pain", "336402": "an insane laugh from a cartoon", "421832": "a scream", "145801": "children screaming", "366083": "a wind-up toy", "381967": "a sliding door",
    "213151": "gears", "415298": "the bell of a bicycle, not of a school", "346220": "a sentence in Swedish", "101314": "a football crowd", "203164": "clear speech in another language", "243571": "children shouting into a microphone",
    "104922": "clear speech in another language", "238211": "clear speech in another language", "60788": "poor recording",
    # A laugh belongs to a woman or to a child, never to both.
    "laugh_woman:244184": "", "laugh_child:119450": "", "laugh_child:213290": "", "laugh_child:58666": "", "laugh_child:333277": "", "laugh_child:92363": "", "laugh_child:241500": "",
    "kids:361400": "used for the school itself",
}
FIRST = {"schoolbell": "64073"}  # the title is right and the model was not sure
NO_KIND = {"weights", "whistle", "treadmill_", "bed_shop", "bed_gym", "bed_cafe", "bed_hall", "rain"}  # drawn by build_places.py, or taken from DEMAND


def main():
    out, *files = sys.argv[1:]
    kept = {}
    for f in files:
        for kind, clips in json.load(open(f, encoding="utf8")).items():
            if kind not in NO_KIND:
                kept[kind] = sorted(({k: c[k] for k in ("id", "title", "by", "licence", "p", "seconds")} for c in clips if c["id"] not in NOT and f"{kind}:{c['id']}" not in NOT), key=lambda c: c["id"] != FIRST.get(kind, c["id"]))
    json.dump(kept, open(out, "w", encoding="utf8", newline="\n"), indent=1, ensure_ascii=False)
    print({k: len(v) for k, v in kept.items()})


if __name__ == "__main__":
    main()
