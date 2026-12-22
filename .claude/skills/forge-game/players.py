#!/usr/bin/env python3
"""Plays seats of the running game, each with a Claude Code process of its own, until the game is over:
players.py [--model <model>] [--effort <level>] <game folder> <seat>=[<guide.md>]...

A subagent would carry the project's instructions, git status and those of all connectors through every call.
These processes only know forge-player.md and their guide, and can only run ./f, the command of their own seat.
Writes seat-<n>-report.md and tokens.md into the game's folder."""
import argparse
import glob
import json
import os
import shlex
import subprocess
import sys
import tempfile
import time
import uuid
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(HERE)))
SESSION = os.path.abspath(os.environ.get("FORGE_CLI_SESSION")
                          or os.path.join(os.environ.get("TMPDIR") or "/tmp", f"forge-cli-{os.getuid()}"))

parser = argparse.ArgumentParser()
parser.add_argument("--model", default="opus")
parser.add_argument("--effort")
parser.add_argument("folder")
parser.add_argument("seats", nargs="+")
options = parser.parse_args()

first = ""
for _ in range(60):  # Forge may not have written the first line yet
    with open(os.path.join(options.folder, "game.jsonl")) as recording:
        first = recording.readline()
    if first.endswith("\n"):
        break
    time.sleep(0.5)
names = [player["name"] for player in json.loads(first)["players"]]
with open(os.path.join(ROOT, ".claude/agents/forge-player.md")) as file:
    instructions = file.read().split("---\n", 2)[2].strip().replace("./forge-cli N", "./f")


def still_playing(seat):
    with open(os.path.join(SESSION, "out" if seat == 1 else f"seat-{seat}/out"), errors="replace") as out:
        if "=== You are out of the game" in out.read():
            return False
    try:
        with open(os.path.join(SESSION, "pid")) as pid:
            os.kill(int(pid.read()), 0)
        return True
    except (OSError, ValueError):
        return False


def play(argument):
    number, guide = argument.split("=", 1)
    seat = int(number)
    system = instructions
    if guide:
        with open(guide) as file:
            system += "\n\n# Your deck guide\n" + file.read()
    others = ", ".join(f"{name} (seat {i})" for i, name in enumerate(names, 1) if i != seat)
    prompt = f"You are seat {seat}, playing {names[seat - 1]}. The others: {others}. The game has started."

    directory = tempfile.mkdtemp(prefix=f"forge-seat-{seat}-")
    command = os.path.join(directory, "f")
    with open(command, "w") as file:
        # Shorter than the time after which the prompt cache expires
        file.write(f"#!/bin/sh\nFORGE_CLI_TIMEOUT=280 FORGE_CLI_SESSION={shlex.quote(SESSION)} exec {shlex.quote(ROOT + '/forge-cli')} {seat} \"$@\"\n")
    os.chmod(command, 0o755)
    session = str(uuid.uuid4())
    base = ["claude", "-p", "--output-format", "json", "--model", options.model, "--system-prompt", system,
            "--tools", "Bash", "--allowedTools", "Bash(./f)", "Bash(./f *)", "--permission-mode", "dontAsk",
            "--setting-sources", "", "--strict-mcp-config", "--disable-slash-commands"]
    if options.effort:
        base += ["--effort", options.effort]
    environment = dict(os.environ, BASH_DEFAULT_TIMEOUT_MS="600000", BASH_MAX_TIMEOUT_MS="600000")
    report = ""
    for attempt in range(6):
        start = ["--session-id", session] if attempt == 0 else ["--resume", session]
        done = subprocess.run(base + start, input=prompt, cwd=directory, env=environment, capture_output=True, text=True)
        try:
            report = json.loads(done.stdout)["result"]
        except (ValueError, KeyError, TypeError):
            report = f"The player stopped with an error: {(done.stderr or done.stdout)[-1000:]}"
            if attempt == 0 and not find_transcript(session):
                break
        if not still_playing(seat):
            break
        prompt = "The game is still going on. Play until it ends or you are out."
    with open(os.path.join(options.folder, f"seat-{seat}-report.md"), "w") as file:
        file.write(report + "\n")
    print(f"## Seat {seat}, {names[seat - 1]}\n{report}\n", flush=True)
    return names[seat - 1], find_transcript(session)


def find_transcript(session):
    home = os.environ.get("CLAUDE_CONFIG_DIR") or os.path.expanduser("~/.claude")
    return next(iter(glob.glob(os.path.join(glob.escape(home), "projects", "*", session + ".jsonl"))), None)


with ThreadPoolExecutor(len(options.seats)) as pool:
    transcripts = [f"{name}={path}" for name, path in pool.map(play, options.seats) if path]
subprocess.run([sys.executable, os.path.join(HERE, "tokens.py"), options.folder, *transcripts], check=True)
