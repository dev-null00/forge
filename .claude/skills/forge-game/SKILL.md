---
name: forge-game
description: Play a Magic game in Forge from the command line, with agents or Forge's AI as opponents. Use when the user types /forge-game or asks to play, test or watch decks against each other in Forge.
argument-hint: <deck> [<deck>...] [ai: <deck>...] [me] [model: sonnet] [format: commander]
---
# Play a Forge game

Arguments: $ARGUMENTS

## Read the arguments
- Each deck is played by its own Claude Code process, in seats 1, 2 and so on, which `players.py` starts. You only start the game and report.
- `me`: you play the first deck (seat 1) yourself. Your calls re-read this whole conversation, so it can cost more than all agents together. If the conversation is long, tell the user once that `/clear` first makes it cheaper.
- Decks after `ai:` are played by Forge's AI. `goldfish [N]` adds opponents that do nothing.
- `model:` is the model for the players (`--model`, default opus), `effort:` how much they think (`--effort`). Without them, don't set any.
- `format:` defaults to commander. Ask only if no deck is named.

Invoking this skill with decks is the user's request to start those players, one per seat, and to spawn one agent to research each deck without a guide, no others.

## Learn decks without a guide
Do this before the game starts, for each deck played by you or an agent. Decks for Forge's AI don't need a guide. The guide is `play-decks/<format>/<deck>.md`, named like the deck's `.dck` file there. Find the decks first, see step 1 under "Start". Look for a guide with a similar name too: "Sefris - v3" may be `Sefris.md`. Only use it if it belongs to the same version of the deck.
1. Ask the user how each deck without a guide wins, all in one AskUserQuestion call with a question per deck (4 at most per call). Take the options from the deck's commander and obvious combos, and always offer "Find out yourself". Do not start the game before the answer. With `me`, ask as well if your own guide doesn't say how the deck wins, and add the answer. Don't open the other guides to check.
2. With `me`, research your own deck yourself. For every other deck spawn one `general-purpose` agent, all in one message, which also keeps their work out of this conversation. They get the same `model:` as the players. Prompt:
   "Write a guide for the Magic deck <path of the .dck> to <path of the .md>. The user says it wins by: <answer>. Follow 'Research a deck' in .claude/skills/forge-game/SKILL.md. Only write that one file. Reply with 'done' or the problem, and nothing about the deck."
3. Wait for all of them, check that the files exist, and tell the user which guides are new. With `me`, mention other ways to win only for your own deck.

### Research a deck
1. `python3 .claude/skills/forge-game/cards.py <deck.dck>` prints every card with its rules text. Trust that over your memory.
2. Start from how the user says it wins: which cards do it, step by step, with the mana needed, and what finds or protects them.
3. Look for other ways to win in the list: infinite combos, engines, drain, combat. Search the web for the commander's usual combos and strategy (EDHREC, Commander Spellbook), and keep only those whose cards are all in this deck. Send only card names, nothing about the user.
4. Check each combo against the rules text: costs, targets, "may", once each turn, and what stops the loop. Leave out what you can't confirm, or mark it as untested.
5. Write the guide as `play-decks/README.md` describes. Put the user's way first, marked "(from the user)", then what you found under "Other ways to win". Leave out "Learned from games" until there are some.

## Start
1. Find each deck, and on a near miss use the obvious match and say so:
   - The user's own decks: `decks/<format>/` in Forge's user folder, which is `~/Library/Application Support/Forge` on macOS, `~/.forge` on Linux and `%APPDATA%\Forge` on Windows. Pass their name.
   - Otherwise the shared ones: pass the path, like `play-decks/commander/Abdel.dck`.
   - An Archidekt id or a deck URL: `./forge-cli add <id>` saves it in `play-decks/<format>/` and among the user's decks, and prints its name.
2. If `./forge-cli` reports that Forge is not built, or sources are newer than the jar, run `./forge-cli build`. Never build while a game runs.
3. `./forge-cli start -p <seats> -d <seat decks in order> <AI decks> -f commander`
   Count only the seats played by you and agents in `-p`; leave it out with one seat. Only if another game is running already, use a session directory of your own: put `FORGE_CLI_SESSION=<scratchpad>/<name> ` in front of every `./forge-cli` and of `players.py`.
4. The game is recorded in the folder printed after "Recording to", with a new one in `games/` for each game. Copy the guide of each seat there for the replay, without opening them: `cp <guide> <folder>/seat-<n>.md`.
5. Start all players with one command, with `run_in_background`:
   `python3 .claude/skills/forge-game/players.py <folder> 1=<guide of seat 1> 2=<guide of seat 2> ...`
   Leave out your own seat with `me`, and the path after `=` if a deck has no guide. The players see only `forge-player.md` and their guide, and can only use their own seat.

## While agents play
You are notified once, when the last player is done; don't poll. If the user asks how the game is going, `./forge-cli replay` shows it.

## Play seat 1 (only with `me`)
- Read `.claude/agents/forge-player.md` for the commands and your own deck guide, `play-decks/<format>/<deck>.md`. Not the guides of the opponents.
- Only use your own seat. Never read the other seats' files in the session directory, the recording in `games/` or the agents' output while the game runs.
- Give your own thoughts with `-m` as `forge-player.md` says, so that the replay has them for seat 1 as well.
- Send several commands in one call, not one call per command: only then is the rest held back after a phase change. Never loop over `ok`; use `resolve`, `end` or `next`.
- After a pass, read the output before you send the next command: it may already be your own turn.
- `next` skips your chance to counter spells. With an answer in hand use `end`.
- Tell the user in a line or two when something important happens. If they ask for the turn, give the game turn, the round, life totals and boards.

## Replay
If the user only wants to see an earlier game, don't start one: `./forge-cli replay <folder>` opens it, without a folder the latest, and `ls games` lists them. It works during a game too, with everything up to then; it shows all hands and thoughts, so leave looking at it to the user. For questions about a finished game, search `games/<folder>/game.jsonl` for `"type":"note"` instead of reading all of it.

## Finish
1. When `players.py` is done, its output has all reports and the token table. It saved them as `seat-<n>-report.md` and `tokens.md` in the game's folder; compare the tables of several games when looking for ways to reduce the cost.
2. End the game with `./forge-cli stop` if it still runs.
3. `./forge-cli replay` opens the replay in the user's browser and prints its path.
4. Report briefly: the path of the replay, winner and round, the plays that decided it, the mistakes, tokens per player, console problems. Fix console problems only if the user asks.
5. Offer to add what was learned, and do it if the user agrees. It belongs in the repository, not in your personal memory, so that everybody has it:
   - how to play a deck: `play-decks/<format>/<deck>.md`, see `play-decks/README.md`
   - how to play any deck: `.claude/agents/forge-player.md`
   - how to run games: this file. Building and code: `AGENTS.md`
