# Working on this repository

Forge is a Magic: The Gathering rules engine with several interfaces, in Java with Maven. This fork adds goldfish opponents and [playing from the command line](docs/Command-Line-Play.md). See [CONTRIBUTING.md](CONTRIBUTING.md) for the general rules.

What you learn about this project belongs in the repository, not in personal notes or memory: here for building and code, in `play-decks` for decks, in `.claude/agents/forge-player.md` and `.claude/skills/forge-game` for playing.

## Build and test
- Run Maven from the root only: `.mvn/maven.config` has a relative path. Always add `-am`, as the modules don't find each other otherwise.
- Build: `./forge-cli build`
- Test some classes, and build the jar: `mvn -q -pl forge-gui-desktop -am install -Dtest='PlayMatchTest,GoldfishModeTest,HeadlessStartupTest,CastRestrictionTest' -Dsurefire.failIfNoSpecifiedTests=false`
- If a test fails, no new jar is made, and `forge-cli` goes on using the old one.
- Results are in `forge-gui-desktop/target/surefire-reports/TEST-TestSuite.xml`. Other `TEST-*.xml` files there may be old.
- Checkstyle fails the build, for example on unused imports.
- Stop running games before building: it replaces the jar they use.

## Running
- The jar has to be started in `forge-gui`, where `res/` is. `forge-cli` takes care of that.
- AI against AI: `./forge-cli sim -d "Deck 1" "Deck 2" -n 1 -s 42`
- Don't edit `forge.preferences` while Forge runs, it is overwritten on exit.
- To teach the AI to play a deck's combos, use the [teach-forge-ai](.claude/skills/teach-forge-ai/SKILL.md) skill.

## The command line game
In `forge-gui-desktop/src/main/java/forge/view`:
- `PlayMatch` - the `play` mode: options, seats, preferences for this game only
- `AddDeck` - the `add` mode: downloads decks with `DeckUrlLoader`
- `ConsoleGuiGame` - one per seat: prompts, commands and output
- `GameRecorder` - writes `games/<game>/game.jsonl`; `.claude/skills/forge-game/replay.py` puts it into `replay.html`
- `GuiConsole` - replaces the graphical interface; everything runs on the one game thread

`forge-cli` runs a game in the background. Its session directory has `in` (a pipe) and `out` for seat 1, and the same in `seat-<n>` for the others.

- Output is read by agents, who pay for every word: print only what changed, and merge repeated lines. Anything printed between log entries stops the merging.
- A command can arrive at a later prompt than it was meant for. Anything that could skip a turn or phase needs a guard, in `ConsoleGuiGame` or in `send`.
- Undo ends at a new phase, a drawn or revealed card, and when another seat is really asked something, so that nobody can take back a play after learning from it. To stop at the right place is better than to rely on it.
- Test with `PlayMatchTest`. To try a long combo, use a small deck made only of its pieces, against decks of basic lands.
