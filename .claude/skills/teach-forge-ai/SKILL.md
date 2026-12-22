---
name: teach-forge-ai
description: Teach Forge's AI to play a deck's combos, and measure whether it does. Use when the user types /teach-forge-ai, asks to make the AI better with a deck, or asks why it doesn't play a combo.
argument-hint: <deck> [<deck>...] [games: 16] [rounds: 2]
---
# Teach Forge's AI a deck

Arguments: $ARGUMENTS

Decks are in `play-decks/<format>/`. Without a deck, ask which. `games:` is the size of a batch, `rounds:` how often you fix and measure again. Teach several decks in one go: a table of four measures all of them in the same batch.

## Workflow
1. **Read the deck:** `python3 .claude/skills/forge-game/cards.py <deck.dck>`, and the guide next to it for the combos that really win games. Check what each tutor can fetch, and which other cards trigger while the combo runs.
2. **Measure first**, see below. Read a few games before you change anything: what goes wrong is often not the combo, but that its pieces are never fetched.
3. **Teach it**, with the first of these that is enough:
   - **Lines in `forge-gui/res/lists/ai-combos.txt`**, no code. `build | Name | slot | slot`: the AI searches for the pieces (also with tutors that sacrifice a creature or pay X), casts them in slot order, keeps them out of combat and doesn't discard them. `aim | Name | source | target`: triggers of the source go to the target until there are enough tokens. Slots of one combo must not share a card; the better card of a slot comes first. `win` only casts a combo when all of it can be paid in one turn.
   - **A loop that exists.** They know cards by what they do, so a new deck may need nothing but `build` lines: `RecursionLoopPlan` (a creature that comes back for mana, and a sacrifice outlet), `ReturnerLoopPlan` (two creatures that return each other), `AlarmLoopPlan`, `AuraUntapLoopPlan`, `ManaLoopPlan`, `FlickerLoopPlan` and others in `forge-ai/src/main/java/forge/ai/simulation`. `ExileLoopPlan` is only for Abdel Adrian.
   - **A plan file**, if the AI knows the combo but gets there too late, see below.
   - **A new plan**, if targets or choices matter. Recognise cards by their abilities, not by name.
4. **Test it** in `FlatMonteCarloCatalogPlanTest`: a small board, one turn, and does the opponent die? Switch each fix off once and see its test fail: often the AI already did it, or the board didn't ask for it. Then run `-Dtest='forge.ai.**'` (2 minutes) before the batch. A failing test means no new jar.
5. **Measure again**, read the games where the combo was whole and did not start, or started and did not win, and fix that.
6. **Stop** after the rounds you were given, or when two in a row bring nothing. Report games, engines and wins before and after, and what still goes wrong. Put what you learned about the deck into its guide, and about teaching in here.

## Measuring
Play a batch with the plans on (`-mc max`; without `-mc` the AI plays none of this). Give decks as absolute paths, and run it in the background:

    seq 1 16 | xargs -P 8 -I{} ./forge-cli sim -d <deck> <deck> <deck> <deck> -f commander -n 1 -s {} -c 1200 -q -mc max -R <folder>

- `python3 .claude/skills/teach-forge-ai/combos.py <folder>`: wins, games in which an engine went off, and for each combo of the list in how many games it was one card short, whole, and in play. The step where the numbers drop is what to work on. `-v` names the turns, `-d` picks a deck.
- `python3 .claude/skills/teach-forge-ai/turns.py <game folder> <from> <to> -d <deck>`: hand, board and plays of those turns.
- Count combos that started. Wins in 16 games are mostly luck: 3 or 6 of 16 can be the same deck.
- Before a change, look in [experiments.md](experiments.md) whether it was tried; afterwards write down what it did to the number, also if it did nothing.
- `-mc max` lets the AI think six times as long as in a match (`-Dforge.ai.think=1` for the usual time). Longer than that didn't help.
- The average of 32 table games is off by up to one turn (error 0.4 to 0.5). Compare the same seeds, and check the end result on seeds that no change was made from.
- The slowest games show the most: ask why a deck with all its pieces didn't win. Losing to an empty library, or discarding the pieces, only shows there.
- The same seed doesn't give the same game, as the AI thinks against a clock. Don't use the computer for anything heavy meanwhile. On 16 cores, 8 games at once use about 90%; 16 games take 15 minutes.
- On another computer, copy the jar and changed files in `res`, and compare their hashes.
- `Stopping slow match as draw` means that `-c` cut the game off. Forge then reports a win for everybody; `combos.py` leaves it out.

## Plan files
`forge-gui/res/lists/ai-plans/<commander>.txt` says which plays are worth more than the AI can see: it looks only to the end of its turn and the next one, so ramp, a commander or a creature in the graveyard look worse than they are. No code to change:

    commander | Galadriel, Light of Valinor
    mana below 5 | ramp / Arbor Elf | 200

- **Conditions:** `always`, `mana below N` and `mana from N` (lands and other mana makers in play), `combo next` (a `build` combo is complete by next turn after this play), `graveyard N` (own creature there of mana value N or more), `reanimation in hand`, `threat` (an opponent shows a whole combo).
- **Plays:** card names, or `ramp`, `commander`, `tutors`, `pieces`, `permanents`, `reanimation`, `hold` (keep the mana), separated by ` / `. If several lines fit, the highest counts.
- **Points are no orders:** a card in play is worth 100-250, the AI's first idea has a bonus of 80, and a tutor for a missing piece has 120 already. 40 breaks a tie, 200 wins against most plays.
- A deck with a plan casts a tutor or piece without comparing only if that completes the combo this turn.
- Compare first where the AI is behind (mana makers on turn 4, the turn of the commander and of the first engine), and write lines for that. Start Java with `-Dforge.ai.plan.log=true` to see each choice that the points changed.

## Where to hook in
| What the AI has to decide | Where |
|---|---|
| Which spell to cast next | `LoopRunner.step` |
| What to do with its own trigger on the stack | `AiController.getSpellAbilityToPlay`, next to `ReturnerLoopPlan.response` |
| Not to waste a piece | `LoopRunner.keptForTheLoop` (runs after the loop was offered its plays) |
| What to search for | `DeckPlan.tutorPicks`, and `PlayerControllerAi.chooseSingleCardForZoneChange` for what goes into play or the graveyard |
| Target of a trigger | `PlayerControllerAi.prepareSingleSa` |
| Whether to use a "may" trigger | `PlayerControllerAi.confirmTrigger` |
| Mode of a "choose one" | `CharmAi` |
| What is sacrificed for a cost | `SacMarks.mark` before the ability is returned |
| Colour of "any colour" mana | `getManaPart().setExpressChoice` |
| Who stays out of combat | `AiAttackController.refreshCombatants` |
| How 15 or more creatures attack | `CrowdAttack` |
| Which cards are discarded | `AiController.getCardsToDiscard` |
| Whether a commander goes to the command zone | `PlayerControllerAi.confirmAction` |

## Traps
- **A play that is never made may be scored wrong.** Sefris held Animate Dead with Griselbrand in the graveyard for five turns: both together were worth more to the AI waiting than Griselbrand in play. Put the hand and board of the real game into a test, with four players, and print the comparison (`-Dflatmc.trace=true`).
- **Saving pieces in `LoopRunner.held`** hides them from the plan as well, and the combo never starts.
- **The deck's own cards break the combo.** Chrome Mox exiled a piece from the hand, Glorious Protector one in play, and Danny Pink drew the whole library when 150 tokens got a counter. Test with every card that triggers in the middle of it.
- **`win` lines only know the last missing piece**, and a fetched card is spent at once unless it is kept. `build` lines fetch the first one too.
- **A complete combo may lack only its start.** Sefris had both creatures in the graveyard and the Altar in play, and no spell to bring one back: the start is a piece to search for as well.
- **A trigger that is put on the stack before the loop resolves after it.** Galadriel's counter for each creature was chosen with 10 creatures and drew cards for 115. Pause the loop until it has resolved.
- **An opponent may punish each draw** (Orcish Bowmasters): `CatalogPlan.lifePerDraw`.
- **Every loop needs an end:** enough to win, a small library, a limit on rounds. The look-ahead plays in copies of the game and must not go round (`isSimulationCopy`).
- **A forced trigger that repeats 50 times is a draw** (`MagicStack`). When the AI chooses to go on, call `clearTriggerRepeats`.
- **Too much of a good thing is slow:** with 100 creatures in play the AI's thinking times out (`AI eval thread at timeout` in the log), and then it casts nothing at all. Make only as many tokens as are needed (40 that only make mana), and let the plan pick plays itself, as `CatalogPlan.spend` does.
- **Check the numbers, not only that something happened.** An attack counted Noble Hierarch's exalted for each of 25 attackers and sent half of what was needed. Compare attackers, blockers and life, and test with the deck's own cards in play.
- **An AI that has won goes on casting.** With 100 attackers with haste it drew its library first. Check how lost games end: `trying to draw cards from empty library` is your own deck's doing if its name is in front.
- **Starting the combo is not winning the game.** Tokens without power don't kill, and those without haste give everybody a turn to answer: look for what ends it on the spot. `CrowdAttack` kills whom it can, or sends what isn't needed to survive the attacks of the others.
