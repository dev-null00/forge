package forge.deck;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.testng.annotations.Test;

import static org.testng.Assert.assertEquals;

public class ArchidektDeckUrlProviderTest {
    private static Map<String, Object> card(final String name, final String... categories) {
        return Map.of("quantity", 1L, "categories", List.of(categories), "card", Map.of("oracleCard", Map.of("name", name)));
    }

    @Test
    public void onlyTheFirstCategoryDecidesTheSection() throws IOException {
        final Map<String, Object> root = Map.of(
                "categories", List.of(
                        Map.of("name", "Maybeboard", "includedInDeck", false),
                        Map.of("name", "Sideboard", "includedInDeck", false)),
                "cards", List.of(
                        card("Sefris of the Hidden Ways", "Commander"),
                        card("Sol Ring", "Ramp", "Sideboard"),
                        card("Entomb", "Tutor", "Maybeboard"),
                        card("Island"),
                        card("Merfolk Looter", "Maybeboard", "Looter"),
                        card("Viscera Seer", "Sideboard", "Sac Outlet")));

        assertEquals(ArchidektDeckUrlProvider.getImportText(root),
                "Commander\n1 Sefris of the Hidden Ways\nMain\n1 Sol Ring\n1 Entomb\n1 Island\nSideboard\n1 Viscera Seer\n");
    }

    @Test
    public void aNumberIsAnArchidektId() throws IOException {
        assertEquals(DeckUrlLoader.normalizeUrl(" 22599232 "), "https://archidekt.com/decks/22599232");
        assertEquals(ArchidektDeckUrlProvider.getDeckId(DeckUrlLoader.normalizeUrl("22599232")), "22599232");
    }

    @Test
    public void namesThatOnlyDifferInCaseAreTaken() throws IOException {
        assertEquals(DeckUrlLoader.getDeckName("Sefris", "1", "https://archidekt.com/decks/1", List.of(new Deck("sefris"))), "Sefris 1");
    }
}
