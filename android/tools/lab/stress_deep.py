"""Does the phonetic network of the app already hear which syllable is the strong one? For a machine with a graphics card.

usage: python stress_deep.py hear <some.npz> [hours]                        what its layers hear at every vowel, next to the file
       python stress_deep.py try <people.npz> <voices.npz> <learners-train.npz>       which layer, by learners who were kept out
       python stress_deep.py exam <layer> <out.onnx> <people.npz> <voices.npz> <learners-train.npz> --on <some.npz> ...

The app runs a large network over every answer to judge its sounds (wav2vec2 XLS-R, 300 million weights, taught to write down
phonemes). Two small networks that began from nothing did not pass the exam of stress_gpu.py. Here only a small head is taught, on
what that large network hears anyway: on the phone it would cost one more output of a graph that runs already, and nothing to
download. The files are the ones of stress_gpu.py.

What is chosen here, the layer and the strength of everything, is chosen with learners of the training half. The test half is
looked at once, with "exam".
"""
from __future__ import annotations

import os
import sys
import time

import numpy as np

SR, HOP = 16000, 80
LAYERS = [4, 8, 12, 16, 20, 24]
NET = "mouthfool/wav2vec2-xls-r-300m-english-phoneme"
AROUND = 2  # frames of 20 ms on each side of the middle of a vowel


def hear(file, hours=1e9):
    import torch
    from transformers import AutoModelForCTC
    net = AutoModelForCTC.from_pretrained(NET).cuda().half().eval()
    z = np.load(file)
    x = np.memmap(file.replace(".npz", ".i16"), np.int16, "r")
    many = len(z["vowels"])
    out = np.lib.format.open_memmap(file.replace(".npz", "-deep.npy"), "w+", np.float16, (many, len(LAYERS), 1024))
    done = np.zeros(many, bool)
    first = np.searchsorted(z["words"][:, 0], np.arange(len(z["where"]) + 1))
    t0, heard = time.time(), 0
    for u, (at, n) in enumerate(z["where"]):
        w = z["words"][first[u]:first[u + 1]]
        if heard > float(hours) * 3600 * SR or not len(w):
            continue
        y = torch.from_numpy(x[at:at + n].astype(np.float32)).cuda()
        y = (y - y.mean()) / torch.sqrt(y.var() + 1e-3)
        with torch.inference_mode():
            h = net(y.half()[None], output_hidden_states=True).hidden_states
            h = torch.stack([h[k][0].float() for k in LAYERS])  # layer, frame, 1024
        heard += n
        i = np.concatenate([np.arange(q[1], q[1] + q[2]) for q in w])
        middle = torch.from_numpy(z["vowels"][i] / 4 - .5).cuda().round().long()
        f = (middle[:, None] + torch.arange(-AROUND, AROUND + 1, device="cuda")).clamp(0, h.shape[1] - 1)
        out[i] = h[:, f].mean(2).permute(1, 0, 2).half().cpu().numpy()
        done[i] = True
        if u % 2000 == 0:
            print(u, "of", len(z["where"]), "sentences", round(heard / SR / 3600, 1), "hours", round(time.time() - t0), "s", flush=True)
    out.flush()
    np.save(file.replace(".npz", "-done.npy"), done)
    print(file, "heard", round(heard / SR / 3600, 1), "hours,", int(done.sum()), "vowels", flush=True)


class Words:
    """The vowels of one layer, word by word."""

    def __init__(self, file, layer):
        import torch
        z = np.load(file)
        done = np.load(file.replace(".npz", "-done.npy"))
        w = z["words"]
        ok = done[w[:, 1]]
        self.x = torch.from_numpy(np.array(np.load(file.replace(".npz", "-deep.npy"), "r")[:, LAYERS.index(layer)])).cuda()
        self.w = w[ok]
        self.right = z["right"][ok] if "right" in z else self.w[:, 3] == self.w[:, 4]
        self.young = z["young"][ok] if "young" in z else np.zeros(ok.sum(), bool)
        self.who = z["who"][ok] if "who" in z else np.zeros(ok.sum(), int)

    def batch(self, which):
        import torch
        w = self.w[which]
        n = w[:, 2]
        of = np.repeat(np.arange(len(w)), n)
        begin = np.concatenate([[0], np.cumsum(n)[:-1]])
        i = np.repeat(w[:, 1] - begin, n) + np.arange(n.sum())
        c = lambda a: torch.from_numpy(np.asarray(a).astype(np.int64)).cuda()  # noqa: E731
        return self.x[c(i)].float(), c(of), c(begin + w[:, 3]), c(begin + w[:, 4])


def head(width, size=1024):
    import torch
    nn = torch.nn

    class Head(nn.Module):
        """What a vowel sounds like, and how it differs from the other vowels of its word."""

        def __init__(self):
            super().__init__()
            self.even = nn.LayerNorm(size)
            self.less = nn.Linear(size, width)
            self.last = nn.Sequential(nn.Dropout(.3), nn.Linear(2 * width, width), nn.ReLU(), nn.Dropout(.3), nn.Linear(width, 1))

        def forward(self, x, word):
            f = torch.tanh(self.less(self.even(x)))
            same = (word[:, None] == word[None]).to(f.dtype)
            return self.last(torch.cat([f, f - same @ f / same.sum(1, keepdim=True)], 1))[:, 0]
    return Head()


def teach(sets, shares, steps=4000, size=256, width=96, seed=0):
    """[sets]: (words, which of them may be used)."""
    import torch
    torch.manual_seed(seed)
    r = np.random.default_rng(seed)
    net = head(width).cuda()
    opt = torch.optim.AdamW(net.parameters(), 1e-3, weight_decay=.05)
    net.train()
    slow = None
    for step in range(steps):
        for g in opt.param_groups:
            g["lr"] = 1e-3 * min(1, step / 200) * (.5 + .5 * np.cos(np.pi * step / steps)) + 1e-6
        s, which = sets[r.choice(len(sets), p=np.array(shares) / sum(shares))]
        x, word, strong, _ = s.batch(r.choice(which, size))
        x = x + x.std() * .1 * torch.randn_like(x)
        z = net(x, word)
        most = torch.full((size,), -1e9, device="cuda").scatter_reduce(0, word, z, "amax").detach()
        total = most + torch.log(torch.zeros(size, device="cuda").scatter_add(0, word, torch.exp(z - most[word])))
        loss = .96 * (total - z[strong]).mean() + .04 * (total[word] - z).mean()
        opt.zero_grad()
        loss.backward()
        torch.nn.utils.clip_grad_norm_(net.parameters(), 2.0)
        opt.step()
        with torch.no_grad():
            now = {k: v.detach() for k, v in net.state_dict().items()}
            slow = {k: v.clone() for k, v in now.items()} if slow is None or step < 200 else {k: slow[k] + (v - slow[k]) * .005 for k, v in now.items()}
    net.load_state_dict(slow)
    return net.eval()


def at_home(net, s, which):
    """How likely it is that the force is where the dictionary has it, for each word."""
    import torch
    out = []
    with torch.no_grad():
        for k in range(0, len(which), 2000):
            x, word, _, home = s.batch(which[k:k + 2000])
            z = net(x, word)
            n = int(word.max()) + 1
            most = torch.full((n,), -1e9, device="cuda").scatter_reduce(0, word, z, "amax")
            out.append((torch.exp(z[home] - most) / torch.zeros(n, device="cuda").scatter_add(0, word, torch.exp(z - most[word]))).cpu().numpy())
    return np.concatenate(out)


def tell(name, p, right):
    a, b = p[right], p[~right]
    if len(b) < 10:
        return f"   {name:22s} {len(a):6d} right: said elsewhere " + ", ".join(f"under {t} {(a < t).mean():.2%}" for t in (.3, .15, .05, .02))
    auc = (b[:, None] < a[None]).mean() + .5 * (b[:, None] == a[None]).mean()
    # What the plan asks for: of what is right, at most 2% may be called wrong.
    t = np.quantile(a, .02)
    return f"   {name:22s} {len(a):6d} right, {len(b):5d} wrong: told apart {auc:.3f}; with 2% of the right ones called wrong {(b < t).mean():.1%} found; " + ", ".join(f"under {q} {(a < q).mean():.2%} and {(b < q).mean():.1%}" for q in (.3, .15, .05, .02))


def try_layers(people, voices, learners):
    for layer in LAYERS:
        p, v, s = Words(people, layer), Words(voices, layer), Words(learners, layer)
        # Learners in five parts, each judged by a head that never heard the people in it.
        part = np.unique(s.who, return_inverse=True)[1] % 5
        for shares in ((.35, .45, .2), (.3, .2, .5)):
            home = np.zeros(len(s.w))
            for k in range(5):
                net = teach([(p, np.arange(len(p.w))), (v, np.arange(len(v.w))), (s, np.flatnonzero(part != k))], shares, seed=k)
                home[part == k] = at_home(net, s, np.flatnonzero(part == k))
            print(f"layer {layer}, shares {shares}", flush=True)
            print(tell("learners kept out", home, s.right), flush=True)
            for name, g in (("children", s.young), ("adults", ~s.young)):
                print(tell(name, home[g], s.right[g]), flush=True)
        del p, v, s


def exam(layer, out, people, voices, learners, on):
    import torch
    sets = [Words(f, layer) for f in (people, voices, learners)]
    nets = [teach([(s, np.arange(len(s.w))) for s in sets], (.35, .45, .2), steps=6000, seed=k) for k in range(3)]
    for f in on:
        s = Words(f, layer)
        home = np.mean([at_home(n, s, np.arange(len(s.w))) for n in nets], 0)
        one = at_home(nets[0], s, np.arange(len(s.w)))
        print(os.path.basename(f), flush=True)
        groups = {"all": np.ones(len(home), bool), "two vowels": s.w[:, 2] == 2, "three and more": s.w[:, 2] > 2, "children": s.young, "adults": ~s.young}
        for name, g in groups.items():
            if g.sum() > 50:
                print(tell(name, home[g], s.right[g]), flush=True)
        print(tell("one head alone", one, s.right), flush=True)
    torch.save([n.state_dict() for n in nets], out.replace(".onnx", ".pt"))


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "hear":
        hear(*a[1:])
    elif a[0] == "try":
        try_layers(*a[1:4])
    else:
        exam(int(a[1]), a[2], a[3], a[4], a[5], a[a.index("--on") + 1:])
