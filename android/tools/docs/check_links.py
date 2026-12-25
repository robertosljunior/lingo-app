"""Do the documents of the Android app point to things that exist? (V05-40)

usage: python android/tools/docs/check_links.py        from the root of the repository; ends with 1 when something is missing

Files, folders and headings inside this repository are looked up. Addresses of the internet are only counted: asking them all would say
more about the day than about the document.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys

LINK = re.compile(r"!?\[(?:[^\]\[]|\[[^\]]*\])*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")


def slug(title):
    """The name GitHub gives to a heading."""
    t = re.sub(r"!?\[([^\]]*)\]\([^)]*\)", r"\1", title.strip()).lower()
    return re.sub(r"\s", "-", re.sub(r"[^\w\s-]", "", t))


def headings(path):
    out, code = {}, False
    for line in open(path, encoding="utf8"):
        code ^= line.startswith("```")
        m = re.match(r"#{1,6}\s+(.*)", line)
        if m and not code:
            s = slug(m[1])
            n = out.get(s, 0)
            out[s] = n + 1
            if n:
                out[f"{s}-{n}"] = 1
    return set(out) | set(re.findall(r'<a (?:id|name)="([^"]+)"', open(path, encoding="utf8").read()))


def main():
    files = [f for f in subprocess.run(["git", "ls-files", "README.md", "android/*.md", "docs/android-next/*.md"], capture_output=True, text=True, check=True).stdout.splitlines() if f.endswith(".md")]
    bad, inside, outside = [], 0, 0
    for f in files:
        text = re.sub(r"```.*?```", "", open(f, encoding="utf8").read(), flags=re.S)
        for link in LINK.findall(text):
            if re.match(r"[a-z]+:", link):
                outside += 1
                continue
            inside += 1
            path, _, mark = link.partition("#")
            there = os.path.normpath(os.path.join(os.path.dirname(f), path)) if path else f
            if not os.path.exists(there):
                bad.append(f"{f}: {link} is not there")
            elif mark and there.endswith(".md") and mark not in headings(there):
                bad.append(f"{f}: {link} has no such heading")
    print(f"{len(files)} documents, {inside} links inside the repository, {outside} to the internet, {len(bad)} broken")
    print("\n".join(bad))
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
