"""Takes one channel of real places from DEMAND without downloading its five gigabytes.

usage: python fetch_demand.py <out folder>

DEMAND (Thiemann, Ito and Vincent, 2013, CC BY 4.0, https://zenodo.org/records/1227121) has five
minutes of each place in sixteen channels. The server hands out any part of a file, so only the
pieces of the archive that hold channel 1 are read.
"""
from __future__ import annotations

import concurrent.futures as cf
import io
import os
import sys
import time
import urllib.request
import wave
import zipfile

import numpy as np
from scipy.signal import resample_poly

PLACES = "DKITCHEN DLIVING NFIELD NPARK NRIVER OHALLWAY OMEETING OOFFICE PCAFETER PRESTO PSTATION SCAFE SPSQUARE STRAFFIC TBUS TCAR TMETRO".split()
SECONDS = 200
RATE = 24000


class Remote(io.RawIOBase):
    """A file on a server that can be read from any position."""

    def __init__(self, url, block=4 << 20):
        self.url, self.block, self.at, self.kept = url, block, 0, {}
        self.size = int(self.get(0, 0)[1]["Content-Range"].split("/")[1])

    def get(self, a, b):
        """The archive is slow to wake up and often gives up at first: patience pays."""
        for t in range(12):
            try:
                with urllib.request.urlopen(urllib.request.Request(self.url, headers={"Range": f"bytes={a}-{b}"}), timeout=180) as r:
                    return r.read(), r.headers
            except OSError:
                if t == 11:
                    raise
                time.sleep(5 + 5 * t)

    def seekable(self):
        return True

    def readable(self):
        return True

    def tell(self):
        return self.at

    def seek(self, o, whence=0):
        self.at = o if whence == 0 else self.at + o if whence == 1 else self.size + o
        return self.at

    def part(self, i):
        if i not in self.kept:
            d = self.get(i * self.block, min(self.size, (i + 1) * self.block) - 1)[0]
            if len(self.kept) > 3:
                self.kept.pop(next(iter(self.kept)))
            self.kept[i] = d
        return self.kept[i]

    def readinto(self, b):
        if self.at >= self.size:
            return 0
        i, o = divmod(self.at, self.block)
        d = self.part(i)[o:o + len(b)]
        b[:len(d)] = d
        self.at += len(d)
        return len(d)


def fetch(place, out):
    path = os.path.join(out, place + ".wav")
    if os.path.exists(path):
        return place + " was there"
    z = zipfile.ZipFile(io.BufferedReader(Remote(f"https://zenodo.org/api/records/1227121/files/{place}_48k.zip/content"), 1 << 20))
    name = next(n for n in z.namelist() if n.endswith("ch01.wav"))
    with z.open(name) as f:
        w = wave.open(io.BytesIO(f.read(44 + SECONDS * 96000)), "rb")
        rate, x = w.getframerate(), np.frombuffer(w.readframes(SECONDS * 48000), np.int16)
    y = resample_poly(x / 32768, RATE, rate)
    with wave.open(path + ".part", "wb") as o:
        o.setnchannels(1)
        o.setsampwidth(2)
        o.setframerate(RATE)
        o.writeframes((np.clip(y, -1, 1) * 32767).astype("<i2").tobytes())
    os.replace(path + ".part", path)
    return f"{place}: {len(y) / RATE:.0f} s, loudness {20 * np.log10(np.sqrt(np.mean(y ** 2)) + 1e-9):.0f} dB"


if __name__ == "__main__":
    os.makedirs(sys.argv[1], exist_ok=True)
    with cf.ThreadPoolExecutor(2) as ex:
        for f in [ex.submit(fetch, p, sys.argv[1]) for p in PLACES]:
            try:
                print(f.result(), flush=True)
            except Exception as e:  # one missing place must not lose the others
                print("failed:", repr(e)[:300], flush=True)
