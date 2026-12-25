"""Says what a learner would say in a bakery, one recording for each turn. Test builds of the app hear
them instead of the microphone (see src/debug/.../MicrophoneSource.kt).

usage: python learner.py <voice pack> <word list> <out dir> [long]        long: a talk among friends that takes twenty minutes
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

LONG = [
    "Hi! It is so nice to hear from you.",
    "I am fine, but I am a little tired today.",
    "I worked a lot this week, and I did not sleep very well.",
    "My boss is on holiday, so I have to do his work too.",
    "On Friday I went to the cinema with my brother.",
    "We saw a film about a man who lives alone on an island.",
    "I liked it, but it was a little too long for me.",
    "After that we ate pizza in a small place near the station.",
    "The pizza was good, but the waiter forgot our drinks.",
    "Yes, I like cooking, but I do not have much time.",
    "I usually make rice, beans and some vegetables.",
    "My mother is from the north, and she taught me to make fish soup.",
    "I would like to travel in July, but I do not know where to go.",
    "Maybe we can go to the mountains, because it is cooler there.",
    "I have never seen snow in my life.",
    "My son wants to see the snow too. He asks me every winter.",
    "He is ten years old, and he loves dinosaurs and football.",
    "We play together every Sunday morning in the park.",
    "Last Sunday it rained, so we stayed at home and played cards.",
    "He always wins, and I think he hides the good cards.",
    "I am learning English because I want to change my job.",
    "I want to work with people from other countries.",
    "It is difficult for me to understand people on the phone.",
    "But when I talk to you, I feel much better.",
    "I think I will practise a little every day.",
    "Yes, that is a good plan for this month.",
    "Thank you for listening to me. You are a good friend.",
]


def voice(pack, words):
    return so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=2, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(pack, "*.onnx"))[0], tokens=os.path.join(pack, "tokens.txt"), lexicon=words))))


def say(tts, text, path):
    """Writes [text] as this learner says it, and returns how many seconds that takes."""
    o = tts.generate(text, sid=20, speed=.95)
    x = resample_poly(np.asarray(o.samples, np.float64), 16000, o.sample_rate)
    sf.write(path, (x / max(1e-3, np.abs(x).max()) * .5).astype(np.float32), 16000, subtype="PCM_16")
    return len(x) / 16000


def main():
    pack, words, out = sys.argv[1:4]
    said = LONG if "long" in sys.argv[4:] else SAID
    os.makedirs(out, exist_ok=True)
    tts = voice(pack, words)
    for i, t in enumerate(said):
        print(f"{i + 1:02d} {say(tts, t, os.path.join(out, f'{i + 1:02d}.wav')):.1f} s  {t}")


if __name__ == "__main__":
    main()
