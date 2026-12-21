# Playing from the command line

Forge can be played without its graphical interface, over plain text. This works for people in a terminal as well as for scripts and AI agents, which read the output and write commands.

`forge-cli` in the root of the repository runs a build from source:

```
./forge-cli build                                          # once, and after changing the code
./forge-cli play -d "My Deck" -g                           # goldfish: an opponent that does nothing
./forge-cli play -d "My Deck" -g 3 -f commander            # goldfish against three opponents
./forge-cli play -d "My Deck" "Other Deck" -f commander    # against the AI
./forge-cli sim -d "My Deck" -g 3 -f commander -n 5 -q     # let the AI goldfish the deck
```

Some decks with a guide on how to play them are in `play-decks`, for example `-d play-decks/commander/Abdel.dck`.

With a release, use `java -jar <forge jar> play ...` in the Forge directory instead.

## Options

- `-d <deck> [<opponent> ...]` - your deck, then a deck for each AI opponent. A deck is the name of a deck in the format's deck folder, a `.dck` file in it, or an absolute path (`forge-cli` also takes relative paths).
- `-g [N]` - add N goldfish opponents, 1 by default. They never play anything, attack or block. If there are only goldfish, their sources can't damage you either.
- `-p <N>` - play the first N decks from separate seats instead of giving them to the AI, see [below](#several-players). Only with `forge-cli start`.
- `-f <format>` - `commander`, `brawl`, `oathbreaker`, ... The default is constructed.
- `-s <seed>` - seed for the random numbers.
- `-D <path>` - absolute directory to load decks from.

These games are not recorded as replays, do not count towards achievements, and do not change your preferences.

## Commands

Every card has a number in parentheses. Enter it to play, target, attack or block with that card, or to tap it for mana. The line in square brackets shows what else is possible.

| Command | |
|---|---|
| `ok` | first button: pass priority, confirm, pay mana automatically |
| `no` | second button: cancel, decline |
| `<id> [<id> ...]` | select cards |
| `p<id>`, `s<id>` | select a player, or an item on the stack |
| `<id>-<id>` | select every card in a range. Cards that only differ in their number are shown together, as in `3x Soldier Token (12-14)` |
| `mana <WUBRGC>` | pay with floating mana |
| `ok always`, `no always` | give the same answer whenever this yes/no question comes up again; `always` forgets these answers |
| `all` | attack with everything |
| `end` | pass until the end of the turn; you are asked again when something is cast or activated. Before your main phase it only passes on to that. In your own turn `end` and `next` have to be repeated if you have not done anything yet |
| `resolve` | pass until the stack is empty, or until an opponent adds a spell or activated ability |
| `next` | pass until your next turn; you are asked earlier if something targets you or your cards, or if you have to choose or block |
| `undo` | take back the last action; not available with several seats |
| `auto` | toggle passing by itself in opponents' turns when you have nothing to play and no creature to sacrifice for mana in response; on by default with several seats |
| `stop [opp] <phase>` | toggle stopping in a phase, for example `stop upkeep` or `stop opp end_of_turn` |
| `b`, `hand`, `gy [p<id>]`, `exile [p<id>]` | look at the battlefield and other zones |
| `card <id>` | rules text of a card |
| `log [n]` | the last log entries |
| `concede`, `quit`, `help` | |

The output leaves out what you have seen already: the status line has everybody at the start of your own turn and then only the players that changed, your hand is listed when it changed, and longer rules text is cut off when it comes up again. `b`, `hand`, `card <id>` and `log` show everything.

Numbered lists are answered with the list numbers, in order if the order matters, or with part of a name to search. An empty line takes the default shown.

You are asked for priority in your main phases and whenever something is on the stack; against an AI also when it attacks and at the end of its turn. `stop` lists these phases and `stop <phase>` or `stop opp <phase>` turns one on or off; by default they are `main1` and `main2`, and `declare attackers` and `end of turn` for opponents.

To block, the prompt names the attacker being blocked. Enter your creatures to block it, or another attacker to switch to that one.

## Driving a game from a script

`start` runs a game in the background, and `send` sends one command per argument and prints the replies:

```
./forge-cli start -d "My Deck" -g -s 42
./forge-cli send ok
./forge-cli send 61 "card 94" end
./forge-cli stop
```

`send` gives up after 100 seconds without a new prompt, because the opponents are still busy. `./forge-cli wait` goes on waiting and prints what happened in the meantime. Set `FORGE_CLI_TIMEOUT` to change the number of seconds. A command is only sent if everything before it has been read, and the remaining commands of a `send` are dropped once the turn or phase changes, so that an `ok` too many does not skip your next phase. For the same reason an `ok` that would pass priority with an empty stack is only sent as the first command.

Set `FORGE_CLI_SESSION` to a directory of your choice for each game to run several at once.

When talking to the `play` mode directly instead, each request for input ends in `forge> ` without a line break.

## Several players

With `-p`, several people, scripts or agents can play the same game, each from a seat of their own. The first N decks belong to the seats 1 to N, and any further decks are played by the AI:

```
./forge-cli start -p 2 -d "Deck 1" "Deck 2" "AI Deck" -f commander
./forge-cli wait --seat 2              # until seat 2 is asked something
./forge-cli send --seat 2 ok
```

A seat is only shown what its player may see. That is not a protection against cheating, though: the output of all seats is in the session directory. `concede` leaves the game to the others, while `quit` ends it for everyone.

## Games between Claude Code agents

In [Claude Code](https://claude.com/claude-code), started in the root of the repository, `/forge-game` sets up a game in which agents play the opponents:

```
/forge-game Abdel "Raph and Mikey" Kefka "Teysa Karlov"
```

The first deck is played by Claude itself, and each further deck by an agent of its own. Add `ai: "Some Deck"` for opponents played by Forge's AI, or `watch` to have agents play every seat. The instructions are in `.claude/skills/forge-game` and `.claude/agents/forge-player.md`. The agents read the guide of their deck in `play-decks` first.
