---
name: forge-game
description: Play a Magic game in Forge from the command line, with agents or Forge's AI as opponents. Use when the user types /forge-game or asks to play, test or watch decks against each other in Forge.
argument-hint: <my deck> <deck> [<deck>...] [ai: <deck>...] [watch] [model: sonnet] [format: commander]
---
# Play a Forge game

Arguments: $ARGUMENTS

## Read the arguments
- The first deck is yours (seat 1). Each further deck is played by its own `forge-player` agent.
- Decks after `ai:` are played by Forge's AI. `goldfish [N]` adds opponents that do nothing.
- `watch`: agents play every seat, you only start the game and report.
- `model:` is the model for the agents. Without it, don't set one.
- `format:` defaults to commander. Ask only if no deck is named.

Invoking this skill with opponent decks is the user's request to spawn those agents: one per seat, no others.

## Start
1. Find each deck, and on a near miss use the obvious match and say so:
   - The user's own decks: `decks/<format>/` in Forge's user folder, which is `~/Library/Application Support/Forge` on macOS, `~/.forge` on Linux and `%APPDATA%\Forge` on Windows. Pass their name.
   - Otherwise the shared ones: pass the path, like `play-decks/commander/Abdel.dck`.
2. If `./forge-cli` reports that Forge is not built, or sources are newer than the jar, run `./forge-cli build`. Never build while a game runs.
3. Use a new session directory in your scratchpad for each game:
   `export FORGE_CLI_SESSION=<scratchpad>/<name>; ./forge-cli start -p <seats> -d <seat decks in order> <AI decks> -f commander`
   Count only the seats played by you and agents in `-p`; leave it out with one seat. Shell state is lost between calls, so repeat the export.
4. Spawn all agents in one message, in the background, with `subagent_type: forge-player` and only this prompt:
   "You are seat N, playing <deck>. Session directory: <dir>. Other decks: <names and seats>. The game has started."
   If that agent type is missing, tell the user to restart Claude Code in this repository instead of using a general agent.

## Play seat 1
- Read `.claude/agents/forge-player.md` for the commands and your own deck guide, `play-decks/<format>/<deck>.md`. Not the guides of the opponents.
- Only use your own seat. Never read the other seats' files in the session directory or the agents' output while the game runs.
- Use `send` with several commands in one call, not one call per command: only then does the guard hold back an `ok` after a phase change. Never loop over `ok`; use `resolve`, `end` or `next`.
- After a pass, read the output before you send the next command: it may already be your own turn.
- `next` skips your chance to counter spells. With an answer in hand use `end`.
- Tell the user in a line or two when something important happens. If they ask for the turn, give the game turn, the round, life totals and boards.

## Finish
1. Wait for the agents' reports; they arrive by themselves. End the game with `./forge-cli stop` if it still runs.
2. Tokens: `python3 .claude/skills/forge-game/tokens.py <output file of each agent>`
3. Report briefly: winner and round, the plays that decided it, your own mistakes, tokens per agent, console problems. Fix console problems only if the user asks.
4. Offer to add what was learned, and do it if the user agrees. It belongs in the repository, not in your personal memory, so that everybody has it:
   - how to play a deck: `play-decks/<format>/<deck>.md`, see `play-decks/README.md`
   - how to play any deck: `.claude/agents/forge-player.md`
   - how to run games: this file. Building and code: `AGENTS.md`
