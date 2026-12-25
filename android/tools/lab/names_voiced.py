"""How is a name with a Brazilian "j" written, so that the voices do not make "chá" of "já"? (V05-04)

usage: python names_voiced.py <folder of phonon.py fetch> <folder with Pocket and refs> [name ...]

names_spelled.py asks a network that knows no ʒ: it takes "Shohown" and "Zhohown" for the same thing. A Brazilian hears at once that
"Choão" is wrong, so here the first sound of these names is listened to with a ruler as well: does the voice hum in it? The other sounds
are judged as before, and "j" as English says it, dʒ, counts as much as ʒ.
"""
from __future__ import annotations

import sys

import numpy as np

import names_spelled as N

# The wanted sounds with "SH" where the voiced one belongs, and ways to write them.
NAMES = {
    "João": ("SH OW0 AW1 N", ["João", "Joao", "Zhoh-oun", "Zhohown", "Joh-own", "Johown", "Joe-own", "Joh-ow", "Jow-own", "Zhwown", "Jwown", "Shohown"]),
    "José": ("SH OW0 Z EH1", ["José", "Jose", "Zhoh-zeh", "Zhozeh", "Joh-zeh", "Jozeh", "Joe-zeh", "Jo-zay", "Joh-zay", "Zhoh-zay"]),
    "Jorge": ("SH AA1 R SH IY0", ["Jorge", "Zhor-zhee", "Zhorzhee", "Jor-jee", "Jorjee", "Jor-zhee", "Georgee", "Jorji", "Shor'shee"]),
    "Joaquim": ("SH OW0 AA0 K IY1 N", ["Joaquim", "Zhoh-ah-keen", "Joh-ah-keen", "Joe-ah-keen", "Johakeen", "Joah-keen", "Zhwah-keen", "Jwah-keen"]),
    "Júnior": ("SH UW1 N IY0 OW0 R", ["Júnior", "Junior", "Zhoo-nee-or", "Joo-nee-or", "Joonyor", "Joonior", "Joo-nyor"]),
    "Júlia": ("SH UW1 L IY0 AH0", ["Júlia", "Julia", "Zhoo-lee-uh", "Joo-lee-uh", "Joolia", "Joo-lya"]),
    "Jéssica": ("SH EH1 S IY0 K AH0", ["Jéssica", "Jessica", "Zheh-see-kuh", "Jeh-see-kuh", "Jessika", "Jesseeka"]),
    "Sérgio": ("S EH1 R SH IY0 OW0", ["Sérgio", "Sergio", "Sehr-zhee-oh", "Sehr-jee-oh", "Serjio", "Serjeeo", "Sair-jee-oh"]),
    "Regiane": ("HH EY0 SH IY0 AA1 N EY0", ["Regiane", "Hay-zhee-ah-nay", "Hay-jee-ah-nay", "Hayjiahnay", "Hey-jee-ah-nee", "Hay-jee-ah-nee"]),
    "Jaqueline": ("SH AA0 K EH0 L IY1 N IY0", ["Jaqueline", "Zhah-keh-lee-nee", "Jah-keh-lee-nee", "Jackelini", "Jahkeleenee"]),
}


def hums(x, rate):
    """The share of the time in which there is a voice in [x], and not only air: by how much it repeats itself between 75 and 350 times a second."""
    from scipy.signal import butter, sosfilt
    y = sosfilt(butter(4, 900, "low", fs=rate, output="sos"), x)
    n, hop, said = int(.03 * rate), int(.005 * rate), []
    loud = np.sqrt(np.mean(np.square(x))) + 1e-9
    for a in range(0, max(1, len(y) - n), hop):
        w = y[a:a + n]
        if len(w) < n:
            break
        w = w - w.mean()
        r = np.correlate(w, w, "full")[n - 1:]
        lags = slice(int(rate / 350), int(rate / 75))
        said.append(r[lags].max() / (r[0] + 1e-12) > .45 and np.sqrt(np.mean(w * w)) > .06 * loud)
    return float(np.mean(said)) if said else 0.


class Ear(N.Judge):
    """The judge of names_spelled.py, for whom the "j" may be ʒ or dʒ, and who tells where it was."""

    def both(self, x, wanted, at):
        from scipy.signal import resample_poly

        import ctc_gop as G
        y = resample_poly(x, 2, 3).astype(np.float32)
        with self.torch.inference_mode():
            z = self.net(self.torch.from_numpy((y - y.mean()) / np.sqrt(y.var() + 1e-7))[None].to(self.where)).logits[0].float()
        ph, bl = G.fold(self.torch.log_softmax(z, -1).cpu().numpy())
        sh, jh = G.PIDX["SH"], G.PIDX["JH"]
        ph[:, sh] = np.logaddexp(ph[:, sh], ph[:, jh])
        ph[:, jh] = ph[:, sh]
        seq = [G.PIDX[G.norm_phone(q)] for q in N.BEFORE + wanted + N.AFTER]
        spans = G.viterbi(ph, bl, seq)[len(N.BEFORE):len(N.BEFORE) + len(wanted)]
        best = np.maximum(ph.max(1), bl)
        marks = [max(ph[t, seq[len(N.BEFORE) + k]] - best[t] for t in range(a, b + 1)) if a >= 0 else -10 for k, (a, b) in enumerate(spans)]
        a, b = spans[at]
        # A frame every 20 ms. The network lights up for a moment only: the sound itself is around it.
        hum = hums(x[max(0, int((a - 1.5) * .02 * 24000)):int((b + 1.5) * .02 * 24000)], 24000) if a >= 0 else 0.
        return float(np.mean(marks)), hum


def main(phonon, pocket, *names):
    import voice_rivals as R
    voices = ["4SZHfMpw-p46Ywgs", "6PWnV0Nq4wu7RVBT", "qIxlZ7Ei8KvWlyQH"]
    ear, letters = Ear(phonon, voices), R.pocket(pocket, True)
    for name in names or NAMES:
        sounds, forms = NAMES[name]
        wanted = sounds.split()
        at = max(k for k, s in enumerate(wanted) if s == "SH") if name in ("Sérgio", "Regiane") else wanted.index("SH")
        rows = []
        for f in forms:
            line = f"Hi, {f}! It's good to see you."
            new = [ear.both(ear.say(line, v, rng=np.random.default_rng(s), delta=.3), wanted, at) for v in voices for s in (3, 4)]
            old = [ear.both(say(line)[0], wanted, at) for say in letters.values() for _ in range(2)]
            rows.append((f, *np.mean(new, 0), *np.mean(old, 0)))
        rows.sort(key=lambda r: -(r[1] + r[3] + 2 * (r[2] + r[4])))
        for f, a, h, b, g in rows:
            print(f"{name:10s} {f:18s} new voices {a:6.2f} hum {h:4.2f}   Grace and Marcus {b:6.2f} hum {g:4.2f}", flush=True)


if __name__ == "__main__":
    main(*sys.argv[1:])
