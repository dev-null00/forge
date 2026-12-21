#!/usr/bin/env python3
"""Turns a recorded game into a page and opens it: replay.py <games folder> [<game>] [--no-open]

The page, replay.html in the game's folder, holds everything it needs. Besides game.jsonl it includes
the files seat-<n>.md (the deck guide that seat played with) and seat-<n>-report.md, if there are any.
"""
import json
import sys
import webbrowser
from pathlib import Path

args = [a for a in sys.argv[1:] if a != "--no-open"]
if len(args) not in (1, 2):
    sys.exit(__doc__)

games = Path(args[0])
recorded = sorted(p.parent for p in games.glob("*/game.jsonl"))  # the names begin with the date
if len(args) == 2:
    matches = [g for g in (Path(args[1]), games / args[1]) if (g / "game.jsonl").is_file()]
else:
    matches = recorded[-1:]
if not matches:
    sys.exit("No such game. Recorded games:\n" + ("\n".join(g.name for g in recorded) or "none yet"))
game = matches[0]

lines = []
for line in (game / "game.jsonl").read_text(encoding="utf-8").splitlines():
    try:
        lines.append(json.loads(line))
    except ValueError:
        break  # the game is still being written, or was stopped in the middle of a line

data = {
    "lines": lines,
    "files": {p.stem: p.read_text(encoding="utf-8") for p in sorted(game.glob("seat-*.md"))},
}
# Escaped, so that no text in the game can end the script element
text = json.dumps(data, ensure_ascii=False, separators=(",", ":")).replace("<", "\\u003c")
page = game / "replay.html"
template = Path(__file__).with_name("replay.html").read_text(encoding="utf-8")
page.write_text(template.replace("/*GAME*/null", text, 1), encoding="utf-8")
print(page.resolve())
if "--no-open" not in sys.argv:
    webbrowser.open(page.resolve().as_uri())
