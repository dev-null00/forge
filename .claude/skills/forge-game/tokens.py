#!/usr/bin/env python3
"""Sums up the tokens in agent transcripts, and saves the table as tokens.md in the game's folder:
tokens.py <game folder> "<deck>=<transcript>"..."""
import json
import os
import sys

rows = ["| Deck | Model | Calls | Starting size | Written | New context | Re-read |",
        "|---|---|---|---|---|---|---|"]
for arg in sys.argv[2:]:
    deck, path = arg.split("=", 1)
    usage = {}  # by message, as a message can span several lines
    model = "?"
    for line in open(path, errors="replace"):
        try:
            message = json.loads(line).get("message") or {}
        except (ValueError, AttributeError):
            continue
        if isinstance(message, dict) and message.get("usage") and message.get("id"):
            usage[message["id"]] = message["usage"]
            model = message.get("model") or model

    def total(key, calls=None):
        return sum(u.get(key) or 0 for u in (usage.values() if calls is None else calls))

    first = list(usage.values())[:1]
    start = sum(total(k, first) for k in ("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens"))
    rows.append(f"| {deck} | {model} | {len(usage)} | {start:,} | {total('output_tokens'):,} | "
                f"{total('input_tokens') + total('cache_creation_input_tokens'):,} | {total('cache_read_input_tokens'):,} |")

table = "\n".join(rows) + "\n"
with open(os.path.join(sys.argv[1], "tokens.md"), "w") as out:
    out.write(table)
print(table, end="")
