#!/usr/bin/env python3
"""Sums up the tokens in agent transcripts: tokens.py <file>..."""
import json
import sys

for path in sys.argv[1:]:
    usage = {}  # by message, as a message can span several lines
    for line in open(path, errors="replace"):
        try:
            message = json.loads(line).get("message") or {}
        except (ValueError, AttributeError):
            continue
        if isinstance(message, dict) and message.get("usage") and message.get("id"):
            usage[message["id"]] = message["usage"]

    def total(key, calls=None):
        return sum(u.get(key) or 0 for u in (usage.values() if calls is None else calls))

    first = list(usage.values())[:1]
    start = sum(total(k, first) for k in ("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens"))
    print(f"{path.rsplit('/', 1)[-1]}: {len(usage)} calls, starting size {start:,}, written {total('output_tokens'):,}, "
          f"new context {total('input_tokens') + total('cache_creation_input_tokens'):,}, re-read {total('cache_read_input_tokens'):,}")
