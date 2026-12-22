package forge.ai.simulation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Lets an AI player start with a given hand and draw given cards in order, also after its library was shuffled: to compare
 * how it plays the cards of a recorded game with what was done there. The AI doesn't know of it.
 */
public final class GivenDraws {
    private static final int HAND = 7;
    private static final Map<Integer, List<Card>> NEXT = new HashMap<>();

    private GivenDraws() {
    }

    /** To be called as the first turn starts. The first cards of the list are the hand; names that the deck lacks are left out. */
    public static void deal(final Player p, final List<String> names) {
        final CardCollection library = new CardCollection(p.getCardsIn(ZoneType.Library));
        for (final Card c : new ArrayList<>(p.getCardsIn(ZoneType.Hand))) {
            library.add(p.getGame().getAction().moveToLibrary(c, 0, null));
        }
        final List<Card> given = new ArrayList<>();
        for (final String name : names) {
            library.stream().filter(c -> c.getName().equals(name) && !given.contains(c)).findFirst().ifPresent(given::add);
        }
        NEXT.put(p.getId(), given);
        p.getZone(ZoneType.Library).setCards(order(p, p.getCardsIn(ZoneType.Library)));
        p.drawCards(HAND);
    }

    /** The shuffled library with the cards that are still to be drawn on top. */
    public static CardCollectionView order(final Player p, final CardCollectionView shuffled) {
        final Game game = p.getGame();
        final List<Card> given = game.isSimulationCopy() ? null : NEXT.get(p.getId());
        if (given == null) {
            return shuffled;
        }
        final CardCollection result = new CardCollection();
        for (final Card g : given) {
            shuffled.stream().filter(c -> c.getId() == g.getId()).findFirst().ifPresent(result::add);
        }
        shuffled.stream().filter(c -> !result.contains(c)).forEach(result::add);
        return result;
    }
}
