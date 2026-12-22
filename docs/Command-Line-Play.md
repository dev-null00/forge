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

## Adding decks

```
./forge-cli add 22599232                                   # the number in https://archidekt.com/decks/22599232/sefris_v3
```

This saves the deck in `play-decks/<format>` and among your Forge decks, and prints the name to play it with. Adding it again updates both, also if you have renamed the file in `play-decks`. Several ids can be given at once, and URLs of Moxfield, Archidekt, TappedOut and MTGGoldfish decks work as well.

Cards are sorted by their first category on Archidekt: the maybeboard is left out, and so is a sideboard with more cards than the format allows. If another deck already has the name, the id is appended to it.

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

Every card has a number in parentheses. Enter it to play, target, attack or block with that card, or to tap it for mana. The line in square brackets shows what `ok` and `no` do, if it is not just to confirm and to cancel. `[phase]` means that it is your main phase and nothing is on the stack.

| Command | |
|---|---|
| `ok` | first button: pass priority, confirm, pay mana automatically |
| `phase` | leave your main phase. `ok` does not do that, so that one too many is harmless |
| `no` | second button: cancel, decline |
| `cast <id> [<target> ...] [pay <id> ...] [hold]` | cast or activate a card, choose these targets, pay automatically (with the named lands first) and resolve it. You are asked if there is something else to choose, or if an opponent responds. With `hold` it stays on the stack, so that you can respond to it |
| `hold` | before the answer to a question that came up while something resolved by itself: stop after that answer, to respond to what is left on the stack |
| `<id> [<id> ...]` | select cards |
| `p<id>`, `s<id>` | select a player, or an item on the stack |
| `<id>-<id>` | select every card in a range. Cards that only differ in their number are shown together, as in `3x Soldier Token (12-14)`; of many, only some numbers are given, as in `236x Slug Token (894 896 898 ... 1364)` |
| `mana <WUBRGC>` | pay with floating mana |
| `ok always`, `no always` | give the same answer whenever this yes/no question comes up again; `always` forgets these answers |
| `all` | attack with everything |
| `end` | pass until the end of the turn; you are asked again when something is cast or activated, or targets you or your cards. Other triggers of your opponents are passed, also in the following turns, until you are asked for priority again. Before your main phase it only passes on to that. In your own turn `end` and `next` have to be repeated if you have not done anything yet |
| `resolve` | pass until the stack is empty, or until an opponent adds a spell or activated ability |
| `next` | pass until your next turn; you are asked earlier if something targets you or your cards, or if you have to choose or block. `next upkeep` stops in your upkeep already, and `next end` at the end of the turn before yours |
| `undo` | take back your whole last command, unless a card was drawn or revealed, the phase has changed, or another player was asked something since. While paying, it cancels the spell |
| `auto` | toggle passing by itself in opponents' turns when you have nothing to play and no creature to sacrifice for mana in response; on by default with several seats |
| `stop [opp] <phase>` | toggle stopping in a phase, for example `stop upkeep` or `stop opp end_of_turn` |
| `b [p<id>]`, `hand`, `gy [p<id>]`, `exile [p<id>]` | look at the battlefield and other zones |
| `card <id>` | rules text of a card |
| `log [n]` | the last log entries |
| `concede`, `quit`, `help` | |

The output leaves out what you have seen already: the status line has everybody at the start of your own turn and then only the players that changed, your hand is listed in full at the start of your turn and then only with its changes, cards in your hand and choices you have seen in this turn are named by their number, and longer rules text is cut off when it comes up again. `b`, `hand`, `card <id>` and `log` show everything.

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

`send` gives up after 100 seconds without a new prompt, because the opponents are still busy. `./forge-cli wait` goes on waiting and prints what happened in the meantime. Set `FORGE_CLI_TIMEOUT` to change the number of seconds. A command is only sent if everything before it has been read, and the remaining commands of a `send` are dropped once the turn or phase changes, so that an `ok` too many does not skip your next phase. They are also dropped after a reply that starts with `!`, which means that a command did nothing. A plain `ok` or `no` that is not the first command does not answer a question that has not come up before in the game. `ok` never leaves your own main phase, use `phase` for that.

`send repeat 10 <command> [...]` sends the same commands ten times, for loops, and prints only the rounds that differ in more than numbers, and the last. It stops when a round goes differently.

Set `FORGE_CLI_SESSION` to a directory of your choice for each game to run several at once.

When talking to the `play` mode directly instead, each request for input ends in `forge> ` without a line break.

## Replays

Games run with `start` are recorded, each in a new folder in `games`, which git ignores. Look at them in the browser, also while they are still going on:

```
./forge-cli replay                     # the latest game
./forge-cli replay <folder>            # another one, see: ls games
```

The replay shows the whole table with everybody's hand, step by step, next to what happened and what the players were thinking. They say so with `send -m`, which the other seats don't see:

```
./forge-cli send -m "I hold Negate, as Kefka can win next turn" end
```

"Graphs" shows each player's share of the cards on board, the mana spent and the spells cast over the whole game. Cards on board can be narrowed down to creatures, lands, tokens and so on. Click in a graph to go to that moment. The mana is estimated from printed costs, as it is not recorded. For a game recorded before there were graphs, run `./forge-cli replay <folder>` again to add them.

The folder has the recording in `game.jsonl`, and the page in `replay.html`, which needs no other files and can be opened or passed on by itself. Files named `seat-<n>.md` and `seat-<n>-report.md` in the folder are shown under "Deck guides". Delete a folder to remove the game. In the `play` mode, `-R <directory>` turns the recording on.

## Several players

With `-p`, several people, scripts or agents can play the same game, each from a seat of their own. The first N decks belong to the seats 1 to N, and any further decks are played by the AI:

```
./forge-cli start -p 2 -d "Deck 1" "Deck 2" "AI Deck" -f commander
./forge-cli 2                          # wait until seat 2 is asked something
./forge-cli 2 ok                       # short for: ./forge-cli send --seat 2 ok
```

A seat is only shown what its player may see. That is not a protection against cheating, though: the output of all seats is in the session directory. `concede` leaves the game to the others, while `quit` ends it for everyone.

## Games between Claude Code agents

In [Claude Code](https://claude.com/claude-code), started in the root of the repository, `/forge-game` sets up a game between agents:

```
/forge-game Abdel "Raph and Mikey" Kefka "Teysa Karlov"
```

Each deck is played by a Claude Code process of its own, which knows only the player instructions and the guide of its deck, and Claude reports the result. Add `ai: "Some Deck"` for opponents played by Forge's AI, or `me` to have Claude play the first deck itself and comment on the game, which costs far more tokens: run `/clear` first. The instructions are in `.claude/skills/forge-game` and `.claude/agents/forge-player.md`. The agents read the guide of their deck in `play-decks` first. If a deck has none, Claude asks you how it wins before the game starts, looks for other ways to win, and writes the guide.
