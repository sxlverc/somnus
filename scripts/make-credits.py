#!/usr/bin/env python3
"""
Generate CREDITS.md from the metadata saved beside each raw recording.

Every shipped sound must be traceable to its source and licence. CC0 imposes no
attribution requirement, but crediting the people whose recordings make the app
work is the decent thing to do, and it is the only record of where a file came
from once it has been trimmed, normalised and re-encoded beyond recognition.

Handles both metadata shapes: Freesound's API (the full-quality path) and
Openverse's (the preview path).
"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RAW = ROOT / "raw-sounds"
ASSETS = ROOT / "app/src/main/assets/sounds"

CC0 = "https://creativecommons.org/publicdomain/zero/1.0/"


def normalise(cat, d):
    """Flatten either metadata shape into one record."""
    if "username" in d:                                    # Freesound API
        return {
            "title": d.get("name", "?"),
            "author": d.get("username", "?"),
            "page": d.get("url") or f"https://freesound.org/s/{d.get('id')}/",
            "seconds": d.get("duration"),
            # Freesound reports bitdepth 0 for a lossy original, which has
            # no such thing. Say nothing rather than "0-bit".
            "detail": (f"{d.get('samplerate', 0) / 1000:.1f} kHz / "
                       + (f"{d['bitdepth']}-bit / " if d.get("bitdepth") else "")
                       + f"{d.get('channels', '?')} ch "
                       f"{(d.get('type') or '').upper()}"),
            "source": "Freesound (original)",
        }
    return {                                               # Openverse
        "title": d.get("title", "?"),
        "author": d.get("creator", "?"),
        "page": d.get("page"),
        "seconds": d.get("seconds"),
        "detail": "preview encode",
        "source": (d.get("provider") or "?").title(),
    }


def main():
    rows = []
    for j in sorted(RAW.glob("*.json")):
        if j.stem.startswith("_"):
            continue
        rows.append((j.stem, normalise(j.stem, json.loads(j.read_text()))))

    out = [
        "# Credits",
        "",
        "Every recording bundled with Somnus is released under the",
        f"[Creative Commons Zero 1.0 Universal]({CC0}) public-domain dedication.",
        "CC0 requires no attribution; these credits are given anyway, out of respect",
        "for the people who made the recordings.",
        "",
        "Sources are trimmed, cross-faded into seamless loops and brought to a common",
        "level by `scripts/process-sounds.sh`, so the shipped files differ",
        "substantially from the originals linked below.",
        "",
        "| Sound | Recording | By | Source | Original |",
        "|---|---|---|---|---|",
    ]
    for cat, r in rows:
        shipped = ASSETS / f"{cat}.ogg"
        mark = "" if shipped.exists() else " *(not shipped)*"
        dur = f"{r['seconds']:.0f}s" if isinstance(r["seconds"], (int, float)) else "?"
        out.append(
            f"| `{cat}`{mark} | [{r['title']}]({r['page']}) | {r['author']} "
            f"| {r['source']} | {dur}, {r['detail']} |"
        )

    out += [
        "",
        "## Generated sounds",
        "",
        "Brown and pink noise are synthesised at runtime by `NoiseGenerator.kt` and",
        "are not recordings. They have no source and no licence to honour.",
        "",
        "## Regenerating",
        "",
        "```sh",
        "python3 scripts/freesound.py login        # once, interactive",
        "python3 scripts/freesound.py fetch rain:321227 ...",
        "./scripts/process-sounds.sh               # raw-sounds/ -> assets, then verifies",
        "python3 scripts/make-credits.py           # this file",
        "```",
        "",
        "Without the originals, `scripts/remaster-assets.py` repairs and re-levels",
        "the shipped loops in place, from a pinned revision so it is safe to re-run.",
        "Either way, `python3 scripts/verify-sounds.py` is the check that the result",
        "is fit to ship; CI runs it on every change.",
    ]
    (ROOT / "CREDITS.md").write_text("\n".join(out) + "\n")

    # The same records, for the Credits screen in the app. Generated from the
    # one source of truth so the file and the screen cannot drift apart.
    asset = ROOT / "app/src/main/assets/credits.json"
    asset.parent.mkdir(parents=True, exist_ok=True)
    asset.write_text(json.dumps(
        {
            "licence": "Creative Commons Zero 1.0 Universal",
            "licenceUrl": CC0,
            "sounds": [
                {
                    "id": cat,
                    "title": r["title"],
                    "author": r["author"],
                    "page": r["page"],
                }
                for cat, r in rows
            ],
        },
        indent=2,
        ensure_ascii=False,
    ) + "\n")
    print(f"wrote {asset.relative_to(ROOT)} ({len(rows)} sounds)")
    print(f"wrote CREDITS.md with {len(rows)} entries")


if __name__ == "__main__":
    main()
