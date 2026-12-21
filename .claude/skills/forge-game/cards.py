#!/usr/bin/env python3
"""Prints the cards of a .dck file with their rules text, as Forge implements them."""
import re
import sys
from pathlib import Path

CARDS = Path(__file__).resolve().parents[3] / "forge-gui/res/cardsfolder"

if len(sys.argv) != 2:
    sys.exit("Usage: cards.py <deck.dck>")

section, deck = "", []
for line in Path(sys.argv[1]).read_text(encoding="utf-8").splitlines():
    if line.startswith("["):
        section = line.strip("[] ")
    elif match := re.match(r"(\d+) ([^|]+)", line):
        deck.append((section, match[1], match[2].strip().rstrip("+")))

# The front face, or the name of both faces, to the card's file
files = {}
wanted = {part for _, _, name in deck for part in name.split(" // ")}
for path in CARDS.rglob("*.txt"):
    with path.open(encoding="utf-8") as file:
        name = file.readline().strip().removeprefix("Name:")
    if name in wanted:
        files[name] = path

section = None
for part, count, name in deck:
    if part != section:
        section = part
        print(f"[{section}]")
    path = files.get(name) or files.get(name.split(" // ")[0])
    if not path:
        print(f"{count} {name}: NOT FOUND")
        continue
    faces = []
    for face in re.split(r"^ALTERNATE$", path.read_text(encoding="utf-8"), flags=re.M):
        field = dict(re.findall(r"^(Name|ManaCost|Types|PT|Loyalty|Oracle):(.*)$", face, flags=re.M))
        cost = field.get("ManaCost", "").replace("no cost", "")
        head = " ".join(filter(None, (field.get("Name"), cost and f"({cost})", field.get("Types"), field.get("PT") or field.get("Loyalty"))))
        faces.append(f"{head}: {field.get('Oracle', '')}".replace("\\n", " / "))
    print(count, " // ".join(faces))
