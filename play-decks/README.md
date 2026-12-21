# Decks and guides for command line games

One folder per format, and for each deck:
- `<deck>.dck` - the deck list. Play it with `./forge-cli play -d "play-decks/commander/Abdel.dck" ...`, or copy it to the format's folder among your Forge decks.
- `<deck>.md` - how to play it, with the same name. Agents read this at the start of each game.

`./forge-cli add <Archidekt id>` downloads a deck list into this folder.

A guide can exist without a deck list. If you change a deck list, check that its guide still fits.

## Writing a guide
Keep it under about 500 words, as it is read in every game: the commanders, the combos step by step with the mana they need, what to keep and what to search for, and what to watch out for. Put what games have shown under "Learned from games": the lesson, not the story. Merge new lessons with old ones, and remove what turned out wrong.
