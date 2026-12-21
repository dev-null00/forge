package forge.view;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertThrows;

public class AddDeckTest extends AITest {
    private static Deck deck(final String name, final String url) {
        final Deck deck = new Deck(name);
        deck.setSourceUrl(url);
        return deck;
    }

    @Test
    public void testUpdatesARenamedFileButNoOtherDeck() throws IOException {
        final File dir = Files.createTempDirectory("add-deck").toFile();
        final File renamed = new File(dir, "Sefris.dck");
        try {
            DeckSerializer.writeDeck(deck("Sefris - v3", "https://archidekt.com/decks/1"), renamed);

            assertEquals(AddDeck.fileFor(deck("Sefris - v4", "https://archidekt.com/decks/1/sefris"), dir), renamed);
            assertEquals(AddDeck.fileFor(deck("Kefka", "https://archidekt.com/decks/2"), dir), new File(dir, "Kefka.dck"));
            assertThrows(IOException.class, () -> AddDeck.fileFor(deck("Sefris", "https://archidekt.com/decks/2"), dir));
        } finally {
            renamed.delete();
            dir.delete();
        }
    }
}
