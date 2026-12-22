# Teaching the AI a combo

What was learned from teaching the AI the loop of Abdel Adrian (`ExileLoopPlan`), to be faster with the next deck.

## Order of work
1. **See what the AI does first.** Play a batch with `sim -mc max -R <folder>` and look at the recordings. The combo plans only run with `-mc on` or `max`; a match in the app has them on.
2. **Read the deck list**, not your memory: which cards are the pieces, which find them (check what each tutor can really fetch), and which other cards of the deck come into play or trigger while the combo runs.
3. **Look for an existing plan** in `forge-ai/src/main/java/forge/ai/simulation` before writing one. The log line `FLATMC-PLANS` shows which it recognized in a deck.
4. **Try the combo list first:** a line in `forge-gui/res/lists/ai-combos.txt` needs no code. It makes tutors fetch the last missing piece, and `ComboAssembly` casts the pieces. Code is only needed when targets or choices matter. Then add the name to `ComboAssembly.COVERED`.
5. **Write the plan and its tests**, then play one batch, and read the turns where the combo could have started and did not.

## Where to hook in
| What the AI has to decide | Where |
|---|---|
| Which spell to cast next | `LoopRunner.step` |
| Not to waste a piece | `LoopRunner.keptForTheLoop` (runs after the loop was offered its plays) |
| What to search for | `DeckPlan.tutorPicks` |
| Target of a trigger | `PlayerControllerAi.prepareSingleSa` |
| Whether to use a "may" trigger | `PlayerControllerAi.confirmTrigger` |
| Which cards to exile, return or fetch | `PlayerControllerAi.chooseSingleCardForZoneChange`, asked once per card |
| Whether a commander goes to the command zone | `PlayerControllerAi.confirmAction` |

## Traps
- **Saving pieces in `LoopRunner.held`** hides them from the plan as well, and the combo never starts.
- **The deck's own cards break the combo.** Chrome Mox exiled a piece from the hand, and Glorious Protector one in play. Test with every card that returns or triggers in the middle of it.
- **The first piece counts too.** `ComboCatalog.missingPieces` only knows the last missing piece, and a fetched card is spent at once unless it is kept.
- **Pieces in the command zone or in exile** are not counted by the combo list.
- **Every loop needs an end:** enough to win, a small library, a limit on rounds. Keep its state per `Game`, so that the look-ahead, which plays in copies, does not go round as well.
- **A forced trigger that repeats 50 times is a draw** (`MagicStack`). When the AI chooses to go on, call `clearTriggerRepeats`.
- **Too much of a good thing is slow:** with hundreds of tokens and triggers a turn takes many minutes. Stop at enough.
- **Winning the combo is not winning the game.** The attack that follows has to be right too.

## Measuring
- Count how often the combo **started**, broke off, and could have started. Wins in 10 or 20 games are mostly luck.
- The same seed does not give the same game: the AI thinks against a clock. For the same reason, don't use the computer for anything heavy meanwhile.
- Make the number of games a multiple of the games played at once. On 16 cores 8 at once use about 90% of the processor.
- `Stopping slow match as draw` in the log means the game was cut off (`-c <seconds>`). Forge then reports a win for everybody; leave it out.
- Decks need absolute paths when the jar is started without `forge-cli`.
- For each test of a fix, switch the fix off once and see that the test fails.
