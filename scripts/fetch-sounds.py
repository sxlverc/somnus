#!/usr/bin/env python3
"""
Find CC0 ambient recordings for Somnus via the Openverse API.

Openverse aggregates Creative Commons media; with license=cc0 every result is
public-domain-equivalent, which is the only licence Somnus ships. Most audio
results are mirrored from Freesound, whose CC0 pool is the best source of long
ambient field recordings.

This script only SEARCHES and DOWNLOADS. Processing into loops is a separate
step (process-sounds.sh), so a bad candidate can be swapped without re-encoding
everything.

Usage:
    fetch-sounds.py search            # list candidates per category
    fetch-sounds.py fetch <id> <n>... # download candidate n of category <id>
"""
import json
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

API = "https://api.openverse.org/v1/audio/"
# Generic client name: never identify the user to a third-party service.
UA = "somnus-sound-fetch/1.0"

RAW = Path(__file__).resolve().parent.parent / "raw-sounds"

# Each category maps to several queries; the first that yields good long
# candidates wins. Queries are deliberately plain - Openverse matches on
# Freesound titles and tags, which are themselves inconsistent.
CATEGORIES = {
    "rain":         ["steady rain", "rain loop", "heavy rain"],
    "thunderstorm": ["thunderstorm rain", "thunder storm", "distant thunder"],
    "campfire":     ["campfire crackling", "bonfire fire crackle"],
    "fireplace":    ["fireplace crackling", "wood stove fire burning"],
    "rainforest":   ["rainforest ambience", "jungle ambience", "tropical forest"],
    "wind":         ["wind howling", "wind trees", "wind ambience"],
    "ocean":        ["ocean waves", "sea waves beach", "surf waves"],
    "stream":       ["stream water flowing", "creek brook water"],
    "crickets":     ["crickets night", "night insects ambience"],
    "wipers":       ["windshield wipers", "windscreen wiper car rain", "car rain interior"],
    "muffled_rain": ["rain inside tent", "rain on roof indoors", "muffled rain window"],
    "train":        ["train interior", "train ride ambience"],
    "airplane":     ["airplane cabin", "aircraft cabin interior"],
    "fan":          ["electric fan", "fan room tone"],
    "waterfall":    ["waterfall", "waterfall close"],
}

MIN_SECONDS = 60       # anything shorter loops too obviously
PREFER_SECONDS = 150   # a few minutes is the goal


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=45) as r:
        return json.load(r)


def search(query, page_size=20):
    qs = urllib.parse.urlencode(
        {"q": query, "license": "cc0", "page_size": page_size}
    )
    try:
        return get(f"{API}?{qs}").get("results", [])
    except Exception as e:
        print(f"    ! query {query!r} failed: {e}", file=sys.stderr)
        return []


def candidates(cat):
    """Collect, de-duplicate and rank candidates for one category."""
    seen, out = set(), []
    for q in CATEGORIES[cat]:
        for r in search(q):
            dur = (r.get("duration") or 0) / 1000.0
            url = r.get("url")
            if not url or r.get("id") in seen or dur < MIN_SECONDS:
                continue
            seen.add(r["id"])
            out.append(
                {
                    "title": (r.get("title") or "?").strip(),
                    "seconds": round(dur, 1),
                    "creator": (r.get("creator") or "?").strip(),
                    "license": f"{r.get('license')} {r.get('license_version') or ''}".strip(),
                    "page": r.get("foreign_landing_url"),
                    "url": url,
                    "provider": r.get("provider"),
                }
            )
        time.sleep(0.4)
    # Longest first, but treat anything past PREFER_SECONDS as equally good so
    # a cleaner 3-minute take is not beaten by a noisy 10-minute one.
    out.sort(key=lambda c: (min(c["seconds"], PREFER_SECONDS), c["seconds"]), reverse=True)
    return out


def do_search():
    index = {}
    for cat in CATEGORIES:
        print(f"\n### {cat}")
        cands = candidates(cat)
        index[cat] = cands
        if not cands:
            print("    (nothing over %ds)" % MIN_SECONDS)
        for i, c in enumerate(cands[:8]):
            print(f"  [{i}] {c['seconds']:7.1f}s  {c['title'][:52]:52s}  {c['license']}")
    (RAW / "_candidates.json").write_text(json.dumps(index, indent=2))
    print(f"\nwrote {RAW / '_candidates.json'}")


def do_fetch(args):
    """Download candidates with curl: the Freesound CDN is slow enough that a
    single blocking read times out on the longer files, and curl can resume."""
    index = json.loads((RAW / "_candidates.json").read_text())
    for spec in args:
        cat, n = spec.split(":")
        c = index[cat][int(n)]
        ext = ".mp3" if ".mp3" in c["url"] else ".ogg"
        dest = RAW / f"{cat}{ext}"
        (RAW / f"{cat}.json").write_text(json.dumps(c, indent=2))
        if dest.exists() and dest.stat().st_size > 0:
            # --continue-at needs a partial file to be a real prefix; trust
            # curl to no-op when the file is already complete.
            pass
        print(f"{cat} <- [{n}] {c['title'][:48]} ({c['seconds']}s)", flush=True)
        rc = subprocess.call([
            "curl", "-sS", "-L", "--continue-at", "-",
            "--retry", "5", "--retry-delay", "3", "--retry-all-errors",
            "--connect-timeout", "30", "--max-time", "900",
            "-A", UA, "-o", str(dest), c["url"],
        ])
        if rc != 0:
            print(f"   ! curl exited {rc}", file=sys.stderr, flush=True)
            continue
        print(f"   -> {dest}  ({dest.stat().st_size // 1024} KiB)", flush=True)


if __name__ == "__main__":
    RAW.mkdir(exist_ok=True)
    if len(sys.argv) < 2 or sys.argv[1] == "search":
        do_search()
    elif sys.argv[1] == "fetch":
        do_fetch(sys.argv[2:])
    else:
        print(__doc__)
