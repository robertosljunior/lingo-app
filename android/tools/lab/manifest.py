"""What exactly is being compared? (P0-01)

usage: python android/tools/lab/manifest.py                     prints the manifest of the versions in VERSIONS and of the code that is checked out
       python android/tools/lab/manifest.py write <file.json>   and keeps it
       python android/tools/lab/manifest.py check <file.json>   ends with 1 when the fixed versions no longer say the same, or a person or an option has come without a card

Everything is read from Git, version by version, so anybody can make it again. Nothing is downloaded and nothing is measured here: it says what a version
is made of. What was measured stands in the sheets of docs/android-next/evidence and docs/android-next/pos-0.5/evidence.
"""
from __future__ import annotations

import hashlib
import json
import re
import subprocess
import sys

A = "android/app/src/main/"
K = A + "kotlin/app/lingo/speak/"
C = "android/core/src/main/kotlin/app/lingo/core/"

# The installers were made on the PC of the owner, with the key that is on their phone.
VERSIONS = {
    "0.3.0": {"commit": "38bfaef19518bd2fa58602f92ed399aaac407bd5", "part": "published before", "apk": None},
    "0.4.0": {"commit": "87d67671eb0a52620b947a1f31741adb7ea97701", "part": "control", "apk": None},
    "0.5.0-beta": {
        "commit": "4f060f04c31b4d75103c424e16b2ea0f932586eb", "part": "candidate, the version that is published",
        "apk": {"file": "lingo-0.5.0-beta-arm64.apk", "bytes": 156916638, "sha256": "13f802623c2f320abe2eaaf95ca6575791c1f3ed693fe526f2c60f6329cddde7", "release": "android-v0.5.0-beta"},
    },
}


def git(*a):
    r = subprocess.run(["git", *a], capture_output=True, check=False)
    return None if r.returncode else r.stdout.decode("utf8").strip()


class Blobs:
    """One Git for all files: a new one for each would take minutes on Windows."""

    def __init__(self):
        self.p = subprocess.Popen(["git", "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.kept = {}

    def __call__(self, name):
        if name not in self.kept:
            self.p.stdin.write(name.encode() + b"\n")
            self.p.stdin.flush()
            size = int(self.p.stdout.readline().split()[2])
            self.kept[name] = self.p.stdout.read(size + 1)[:-1]
        return self.kept[name]


blob = Blobs()


class Version:
    def __init__(self, ref):
        self.ref = ref
        self.files = {}
        for line in (git("ls-tree", "-r", "-l", ref, "--", "android/app/src/main", "android/core/src/main", "android/gradle", "android/app/build.gradle.kts") or "").split("\n"):
            m = re.match(r"\d+ blob (\w+)\s+(\d+)\t(.*)", line)
            if m:
                self.files[m[3]] = (m[1], int(m[2]))

    def bytes(self, path):
        return blob(self.files[path][0]) if path in self.files else None

    def text(self, path):
        b = self.bytes(path)
        return "" if b is None else b.decode("utf8")

    def sha(self, path):
        b = self.bytes(path)
        return None if b is None else hashlib.sha256(b).hexdigest()


def first(pattern, text, default=None):
    m = re.search(pattern, text, re.S)
    return m[1] if m else default


def build(v):
    gradle, libs = v.text("android/app/build.gradle.kts"), v.text("android/gradle/libs.versions.toml")
    return {
        "version": first(r'versionName = "([^"]+)"', gradle), "code": int(first(r"versionCode = (\d+)", gradle, "0")),
        "android": [int(first(r"minSdk = (\d+)", gradle, "0")), int(first(r"targetSdk = (\d+)", gradle, "0"))],
        "database": int(first(r"\bversion = (\d+), exportSchema", v.text(K + "data/Db.kt"), "0")),
        "libraries": {k: first(rf'(?m)^{k} = "([^"]+)"', libs) for k in ("onnxruntime", "sherpa", "litertlm", "composeBom", "navigation", "kotlin")},
    }


def packs(v):
    path = A + "assets/models.json"
    j = json.loads(v.text(path) or '{"packs": []}')
    return {
        "catalogue sha256": v.sha(path),
        "packs": [{"id": p["id"], "required": p["required"], "only when asked for": bool(p.get("manual")), "files": len(p["files"]), "bytes": sum(f["bytes"] for f in p["files"]),
                   "sha256 of its files": hashlib.sha256("\n".join(sorted(f["sha256"] for f in p["files"])).encode()).hexdigest()} for p in j["packs"]],
    }


def networks(v):
    """What comes inside the installer and decides something: networks, tables and lists."""
    out = {}
    for path, (_, size) in sorted(v.files.items()):
        name = path[len(A + "assets/"):]
        if path.startswith(A + "assets/") and "/" not in name and re.search(r"\.(onnx|bin|json|tsv|txt)$", name):
            out[name] = {"bytes": size, "sha256": v.sha(path)}
    return out


def options(v):
    """Each choice, whose it is, and what holds before anybody chooses."""
    s = v.text(K + "data/Settings.kt")
    out = {}
    for m in re.finditer(r"(?m)^    (?:val (\w+): Flow<([^=]+)> =|fun (\w+)\(profile: Long\): Flow<([^=]+)> =) (.*)$", s):
        name, kind, code = m[1] or m[3], (m[2] or m[4]).strip(), m[5]
        if name in ("currentProfile", "qwenFor", "askedToKeep", "news"):
            continue
        default = "on" if '!= "off"' in code or code.rstrip().endswith("?: true }.distinctUntilChanged()") else "off" if '== "on"' in code or "== true" in code or ", false)" in code else first(r"\?: ([\w.]+)", code) or ("usual" if "MORE_TIME" in code else "what is on the phone" if name == "mind" else "follows the learner")
        out[name] = {"of": "the phone" if m[1] else "each profile", "kind": kind, "before anybody chooses": default}
    return out


def routes(v):
    shell = v.text(K + "ui/Shell.kt")
    line = v.text(C + "voice/Line.kt")
    entries = lambda name: re.findall(r"\b([A-Z_]{3,})\(\"", first(rf"enum class {name}\([^)]*\) \{{(.*?)\n\}}", line, ""))  # noqa: E731
    return {
        "screens": sorted(set(re.findall(r"@Serializable data (?:object|class) (\w+)", shell))), "a line is said for": entries("Purpose"), "engines": entries("Engine"),
        "sound leaves by": ["loudspeaker", "wire", "Bluetooth"], "talk": ["written", "language model"], "people": ["one", "group"],
    }


def people(v):
    voices, stage = v.text(K + "speech/Voices.kt"), v.text(K + "talk/Stage.kt")
    timbre = v.text(C + "voice/Timbre.kt")
    blocks = [l.split(" | ")[:2] for l in v.text(A + "assets/voice-blocks.txt").split("\n") if " | " in l and " | = " not in l and not l.startswith("#")]
    faces = {}
    for path in v.files:
        m = re.match(re.escape(A) + r"assets/people/(\w+)/(.+)", path)
        if m:
            faces.setdefault(m[1], []).append(path)
    names = {"Pack.ENGLAND": "england", "Pack.NORTH": "north", "Pack.ELDER": "elder", "Pack.IRELAND": "ireland", "Pack.SCOTLAND": "scotland", "Pack.WORLD": "world", "Pack.AMERICA": "america"}
    out = {}
    for m in re.finditer(r'id = "(\w+)", name = "([^"]+)", fullName = "[^"]+", age = (\d+), accent = Accent\.(\w+), city = "([^"]+)"', v.text(C + "people/People.kt")):
        who = m[1]
        t = first(rf'"{who}" to (Throat\.\w+\([^)]*\))', voices)
        if t is None:
            continue  # somebody whose voice has not been found yet
        r, s = re.match(r"Throat\.Recording\((\d+)", t), re.match(r"Throat\.Speaker\((Pack\.\w+), (\d+)", t)
        usual = f"pocket {r[1]}" if r else f"piper {names.get(s[1], s[1])} {s[2]}"
        new = first(rf'"{who}" to Timbre\("([^"]+)"', timbre)
        count = lambda name: sum(b[0] == name for b in blocks)  # noqa: E731
        out[who] = {
            "name": m[2], "age": int(m[3]), "accent": m[4], "city": m[5], "usual voice": usual, "new voice": f"phonon {new}" if new else None,
            "readings it may not give as an example": {"usual": count(usual), "new": count(f"phonon {new}") if new else None},
            "laugh": first(rf'"{who}" to Laugh\(("\w+", \d+)', stage), "face": hashlib.sha256("".join(v.files[p][0] for p in sorted(faces.get(who, []))).encode()).hexdigest()[:16] if who in faces else None,
        }
    return out


def manifest():
    out = {}
    for name, about in {**VERSIONS, "checked out": {"commit": git("rev-parse", "HEAD"), "part": "work in progress", "apk": None}}.items():
        v = Version(about["commit"])
        out[name] = {**about, "date": git("show", "-s", "--format=%cI", about["commit"]), **build(v), **packs(v), "networks and tables": networks(v), "options": options(v), "routes": routes(v), "people": people(v)}
    return out


def main():
    m = manifest()
    text = json.dumps(m, indent=1, ensure_ascii=False)
    if len(sys.argv) < 2:
        return print(text)
    path = sys.argv[2]
    if sys.argv[1] == "write":
        # The work in progress has no place in a fixed record: it is another one after every commit.
        m.pop("checked out")
        open(path, "w", encoding="utf8", newline="\n").write(json.dumps(m, indent=1, ensure_ascii=False) + "\n")
        for name, v in m.items():
            print(f"{name}: code {v['code']}, database {v['database']}, {len(v['people'])} people, {sum(bool(p['new voice']) for p in v['people'].values())} with a new voice, {len(v['options'])} options, "
                  f"{len(v['networks and tables'])} networks and tables, packs {', '.join(p['id'] for p in v['packs'])}")
        return None
    kept, bad = json.load(open(path, encoding="utf8")), []
    for name in VERSIONS:
        if kept.get(name) != m[name]:
            bad.append(f"{name} is no longer what was written down")
    last, now = m["0.5.0-beta"], m["checked out"]
    for what in ("people", "options"):
        for k in now[what].keys() ^ last[what].keys():
            bad.append(f"{what}: {k} {'has come' if k in now[what] else 'is gone'} since 0.5.0-beta")
    print("\n".join(bad) or "the manifest holds")
    sys.exit(bool(bad))


if __name__ == "__main__":
    main()
