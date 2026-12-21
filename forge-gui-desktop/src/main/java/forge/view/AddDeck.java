package forge.view;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import com.google.common.collect.Iterables;

import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.DeckSection;
import forge.deck.DeckUrlLoader;
import forge.deck.io.DeckSerializer;
import forge.deck.io.DeckStorage;
import forge.game.GameType;
import forge.model.FModel;
import forge.util.storage.IStorage;

/** Command line mode to download decks into the user's deck folders. */
final class AddDeck {
    private AddDeck() { }

    /** Returns whether all decks were added. */
    static boolean add(final String[] args) {
        final boolean copy = args.length > 2 && "-o".equals(args[1]);
        final List<String> sources = Arrays.asList(args).subList(copy ? 3 : 1, args.length);
        if (sources.isEmpty()) {
            System.out.println("Syntax: forge.exe add [-o <directory>] <Archidekt deck id or deck URL> ...");
            System.out.println("\t-o - also save the decks in the format's folder in this absolute directory");
            return false;
        }
        FModel.initialize(null, null);

        boolean success = true;
        for (final String source : sources) {
            try {
                add(source, copy ? new File(args[2]) : null);
            } catch (final IOException e) {
                System.out.println("Could not add " + source + ": " + e.getMessage());
                success = false;
            }
        }
        return success;
    }

    private static void add(final String source, final File copyDir) throws IOException {
        final Deck deck = DeckUrlLoader.download(source, Iterables.concat(
                SimulateMatch.deckStoreFor(GameType.Commander), SimulateMatch.deckStoreFor(GameType.Constructed)));
        final DeckFormat format = deck.getDeckFormat();
        final GameType type = format == DeckFormat.Commander ? GameType.Commander
                : format == DeckFormat.Brawl ? GameType.Brawl : GameType.Constructed;

        // Deck sites don't limit the sideboard, and many people keep their spare cards there
        final int sideboard = deck.has(DeckSection.Sideboard) ? deck.get(DeckSection.Sideboard).countAll() : 0;
        if (format.getSideRange() != null && sideboard > format.getSideRange().getMaximum()) {
            deck.get(DeckSection.Sideboard).clear();
            System.out.println("Left out the sideboard: " + sideboard + " cards are too many for " + type);
        }

        final File copy = copyDir == null ? null : fileFor(deck, new File(copyDir, type.name().toLowerCase()));
        final IStorage<Deck> store = SimulateMatch.deckStoreFor(type);
        final boolean replaced = store.contains(deck.getName());
        store.add(deck);
        System.out.println((replaced ? "Updated: " : "Added: ") + deck.getName());
        if (copy != null) {
            copy.getParentFile().mkdirs();
            DeckSerializer.writeDeck(deck, copy);
            System.out.println("Saved to: " + copy);
        }
        final String problem = format.getDeckConformanceProblem(deck);
        if (problem != null) {
            System.out.println("Warning: it is not a legal " + type + " deck: it " + problem);
        }
        System.out.println("Play it with: -d \"" + deck.getName() + "\"" + (type == GameType.Constructed ? "" : " -f " + type.name().toLowerCase()));
    }

    /** The file that has this deck already, whatever its name, or else a new one. */
    static File fileFor(final Deck deck, final File dir) throws IOException {
        final File[] files = dir.listFiles(DeckStorage.DCK_FILE_FILTER);
        if (files != null) {
            for (final File file : files) {
                final Deck saved = DeckSerializer.fromFile(file);
                if (saved != null && DeckUrlLoader.isSameSourceDeck(deck.getSourceUrl(), saved.getSourceUrl())) {
                    return file;
                }
            }
        }
        final File file = new File(dir, deck.getBestFileName() + DeckStorage.FILE_EXTENSION);
        if (file.exists()) {
            throw new IOException("another deck has the file " + file + ", rename one of them");
        }
        return file;
    }
}
