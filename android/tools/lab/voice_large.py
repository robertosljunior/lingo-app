"""Two voices that are too large for a phone, as a measure of what is possible (V05-07). For a machine with a graphics card.

usage: python voice_large.py chatterbox <folder with refs/grace.wav and refs/marcus.wav> <out folder>
       python voice_large.py vibevoice <clone of github.com/microsoft/VibeVoice> <out folder>

Chatterbox Turbo (Resemble AI, MIT) speaks like the recordings that Grace and Marcus of the app come from. VibeVoice Realtime 0.5B
(Microsoft, MIT) has voices of its own; Emma and Carter are used. They say the frozen lines of data/voice_lines.tsv and are scored
like all the others, with voice_audit.py. Neither goes into the app: they run in PyTorch, and Chatterbox writes an inaudible mark
into everything it says.
"""
from __future__ import annotations

import copy
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)


def lines():
    rows = [dict(zip(("id", "set", "kind", "text"), l.rstrip("\n").split("\t"))) for l in open(os.path.join(HERE, "data", "voice_lines.tsv"), encoding="utf8")][1:]
    return [r for r in rows if r["set"] == "dev"]


def chatterbox(folder):
    import torch
    # With a newer numpy than its makers had, a recording and its spectrum arrive in double precision and fit nothing else.
    for name in ("from_numpy", "as_tensor", "tensor"):
        setattr(torch, name, lambda a, *r, _as=getattr(torch, name), **k: _as(a.astype(np.float32) if isinstance(a, np.ndarray) and a.dtype == np.float64 else a, *r, **k))
    from chatterbox.tts_turbo import ChatterboxTurboTTS
    m = ChatterboxTurboTTS.from_pretrained(device="cuda")

    def one(name):
        ref = os.path.join(folder, "refs", name + ".wav")

        def say(text):
            torch.manual_seed(7)
            return m.generate(text, audio_prompt_path=ref).squeeze().float().cpu().numpy(), m.sr
        return say
    return {"us woman": one("grace"), "us man": one("marcus")}


def vibevoice(clone):
    import glob
    import pickle
    import types

    import torch
    from vibevoice.modular.modeling_vibevoice_streaming_inference import VibeVoiceStreamingForConditionalGenerationInference as Net
    from vibevoice.processor.vibevoice_streaming_processor import VibeVoiceStreamingProcessor
    from huggingface_hub import snapshot_download
    from vibevoice.modular.modular_vibevoice_text_tokenizer import VibeVoiceTextTokenizerFast as Words
    # Asked for by its name, the table of words is not found by this version of the library; the same files from a folder are.
    folder, real = snapshot_download("Qwen/Qwen2.5-0.5B", allow_patterns=["*.json", "merges.txt"]), Words.from_pretrained.__func__
    Words.from_pretrained = classmethod(lambda c, name, **k: real(c, folder, **k))
    name, rev = "microsoft/VibeVoice-Realtime-0.5B", "6bce5f06044837fe6d2c5d7a71a84f0416bd57e4"
    reader = VibeVoiceStreamingProcessor.from_pretrained(name, revision=rev)
    net = Net.from_pretrained(name, revision=rev, torch_dtype=torch.float32, device_map="cuda", attn_implementation="sdpa").eval().float()
    net.set_ddpm_inference_steps(num_steps=5)

    class Careful(pickle.Unpickler):
        """A file with a voice may hold numbers and the shapes they came in, and nothing that could run."""
        fine = {("collections", "OrderedDict"), ("torch", "Size"), ("torch", "device"), ("torch._utils", "_rebuild_tensor_v2"),
                ("transformers.modeling_outputs", "BaseModelOutputWithPast"), ("transformers.cache_utils", "DynamicCache"), ("transformers.cache_utils", "DynamicLayer")}

        def find_class(self, module, name):
            if (module, name) not in self.fine:
                raise pickle.UnpicklingError(f"{module}.{name} is no part of a voice")
            return super().find_class(module, name)

    def single(o):
        """Everything in the precision of the network, wherever it hides."""
        if torch.is_tensor(o):
            return o.float() if o.is_floating_point() else o
        if isinstance(o, dict):
            for k in list(o):
                o[k] = single(o[k])
        elif isinstance(o, (list, tuple)):
            return type(o)(map(single, o))
        elif hasattr(o, "__dict__"):
            for k, v in list(vars(o).items()):
                setattr(o, k, single(v))
        return o

    def one(who):
        # The careful reader of the library does not know the dictionary this file is made of.
        heard = torch.load(glob.glob(os.path.join(clone, "demo", "voices", "streaming_model", f"en-{who}_*.pt"))[0], map_location="cuda", weights_only=False, pickle_module=types.SimpleNamespace(Unpickler=Careful, load=lambda f, **k: Careful(f, **k).load(), UnpicklingError=pickle.UnpicklingError, __name__="careful"))
        heard = single(heard)

        def say(text):
            torch.manual_seed(7)
            x = reader.process_input_with_cached_prompt(text=text.replace("’", "'"), cached_prompt=heard, padding=True, return_tensors="pt", return_attention_mask=True)
            x = {k: v.to("cuda") if torch.is_tensor(v) else v for k, v in x.items()}
            o = net.generate(**x, max_new_tokens=None, cfg_scale=1.5, tokenizer=reader.tokenizer, generation_config={"do_sample": False}, verbose=False, all_prefilled_outputs=copy.deepcopy(heard))
            return o.speech_outputs[0].squeeze().float().cpu().numpy(), 24000
        return say
    return {"us woman": one("Emma"), "us man": one("Carter")}


def main(engine, folder, out):
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    clips = []
    for part, say in {"chatterbox": chatterbox, "vibevoice": vibevoice}[engine](folder).items():
        say("Good morning.")
        for r in lines():
            t = time.time()
            x, rate = say(r["text"])
            made = time.time() - t
            name = f"{engine}--{part}--{r['id']}.flac"
            sf.write(os.path.join(out, name), np.clip(x, -1, 1), int(rate), subtype="PCM_16")
            clips.append({"who": part, "arm": engine, "id": r["id"], "kind": r["kind"], "text": r["text"], "file": name, "clipped": float((np.abs(x) >= 1).mean()), "first": round(made, 3), "made": round(made, 3), "long": round(len(x) / rate, 3)})
        print(engine, part, "done", flush=True)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


if __name__ == "__main__":
    main(*sys.argv[1:])
