package forge.ai.simulation;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;

/**
 * The opening hand of a deck with a plan (see {@link PlayPoints}): it needs mana and a way to its combo. With more than two
 * players the first mulligan is free, so a hand without either goes back once; after that, mana is enough.
 */
public final class PlanHand {
    /** Lands and cheap mana makers of a hand that is not sent back for free. */
    private static final int SOURCES = 3;
    private static final int MOST_LANDS = 5;

    private PlanHand() {
    }

    /** Whether to keep a hand that can cast something and has this many lands and cheap mana makers. */
    static boolean keep(final Player ai, final CardCollectionView kept, final int lands, final int makers) {
        if (lands < 2 && makers < 2 || lands > MOST_LANDS) {
            return false;
        }
        final boolean free = ai.getStats().getMulliganCount() == 0 && ai.getGame().getPlayers().size() > 2;
        return !free || lands + Math.min(makers, 2) >= SOURCES && kept.stream().anyMatch(c -> isKey(ai, c));
    }

    /** A piece of a combo, or what searches for one. */
    public static boolean isKey(final Player ai, final Card c) {
        if (c.isLand()) {
            return false;
        }
        if (CatalogPlan.isPiece(ai, c) || ExileLoopPlan.isPieceFor(ai, c)) {
            return true;
        }
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (finds(CatalogPlan.search(sa)) || finds(sa)) {
                return true;
            }
        }
        for (final Trigger t : c.getTriggers()) {
            if ("Card.Self".equals(t.getParam("ValidCard")) && finds(t.ensureAbility())) {
                return true;
            }
        }
        return false;
    }

    /** Whether it searches the library for something else than a land. */
    private static boolean finds(final SpellAbility sa) {
        return sa != null && sa.getApi() == ApiType.ChangeZone && ZoneType.Library.name().equals(sa.getParam("Origin"))
                && !sa.hasParam("Defined")
                && !sa.getParamOrDefault("ChangeType", "Card").matches("(Land|Basic|Plains|Island|Swamp|Mountain|Forest).*");
    }
}
