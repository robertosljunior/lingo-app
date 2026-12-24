"""Says what a learner would say in a bakery, one recording for each turn. Test builds of the app hear
them instead of the microphone (see src/debug/.../MicrophoneSource.kt).

usage: python learner.py <voice pack> <word list> <out dir>
"""
import glob
import os
import sys

import numpy as np
import sherpa_onnx as so
import soundfile as sf
from scipy.signal import resample_poly

SAID = [
    "Good morning! I would like a coffee and a piece of cake, please.",
    "What kinds of cake do you have today?",
    "I think I will take the chocolate one. It looks very good.",
    "With a little milk, but no sugar, please.",
    "How much is it all together?",
    "Can I pay with my card?",
    "Thank you very much. This is a lovely place.",
    "Hello! I am fine, thank you. And how are you?",
    "I work in an office, and I go there by bus every morning.",
    "Last weekend I went to the beach with my family.",
    "Sorry, can you say that again, please?",
    "That sounds like a very good idea. I will try it tomorrow.",
    "See you soon. Have a nice day!",
    "Hi everybody! Can you hear me?",
    "I can bring the meat and some cold drinks.",
    "Saturday is better for me. Is six o'clock okay for you?",
    "What does barbecue mean?",
    "I don't eat meat, but I like fish.",
    "My sister can bring some music.",
    "Can we start a little later?",
    "How many people are coming?",
    "I think it will be a lot of fun.",
    "Great idea! See you there. Bye!",
]


def main():
    pack, words, out = sys.argv[1:4]
    os.makedirs(out, exist_ok=True)
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=2, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(pack, "*.onnx"))[0], tokens=os.path.join(pack, "tokens.txt"), lexicon=words))))
    for i, t in enumerate(SAID):
        o = tts.generate(t, sid=20, speed=.95)
        x = resample_poly(np.asarray(o.samples, np.float64), 16000, o.sample_rate)
        sf.write(os.path.join(out, f"{i + 1:02d}.wav"), (x / max(1e-3, np.abs(x).max()) * .5).astype(np.float32), 16000, subtype="PCM_16")
        print(f"{i + 1:02d} {len(x) / 16000:.1f} s  {t}")


if __name__ == "__main__":
    main()
