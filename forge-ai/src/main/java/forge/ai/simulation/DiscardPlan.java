package forge.ai.simulation;

import java.util.List;
import java.util.function.Predicate;

import forge.game.card.Card;
import forge.game.cost.CostDiscard;
import forge.game.cost.CostPart;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * A reanimation deck with a big creature in the hand and a permanent that discards for free (Ghostly Pilferer, Psychic Frog):
 * the creature goes to the graveyard before the spell that brings it back is cast, or for the venture of Sefris.
 */
final class DiscardPlan {
    private static final int BIG = 6;

    private DiscardPlan() {
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (ai.getGame().isSimulationCopy() || PlayPoints.of(ai) == null || buried(ai) && !LifeDrawPlan.waitsInHand(ai)) {
            return null;
        }
        final int mana = PlayPoints.sources(ai);
        if (ai.getCardsIn(ZoneType.Hand).stream().noneMatch(c -> isBig(c) && c.getCMC() > mana)) {
            return null;
        }
        final boolean comesBack = ai.isCardInPlay("Sefris of the Hidden Ways") || candidates.stream().anyMatch(sa -> sa != null
                && sa.isSpell() && ComboPlan.isReanimationSpell(sa.getHostCard()) && sa.getHostCard().getCMC() <= mana);
        for (final SpellAbility sa : candidates) {
            if (comesBack && sa != null && discardsForFree(sa)) {
                sa.setActivatingPlayer(ai);
                if (approve.test(sa)) {
                    VetoLog.note(ai, "discard | " + sa.getHostCard().getName());
                    return sa;
                }
            }
        }
        return null;
    }

    private static boolean isBig(final Card c) {
        return c.isCreature() && c.getCMC() >= BIG && ComboPlan.isBigTarget(c);
    }

    private static boolean buried(final Player ai) {
        return ai.getCardsIn(ZoneType.Graveyard).stream().anyMatch(DiscardPlan::isBig);
    }

    private static boolean discardsForFree(final SpellAbility sa) {
        if (!sa.isActivatedAbility() || !sa.getHostCard().isInPlay() || sa.getPayCosts() == null || sa.usesTargeting()) {
            return false;
        }
        final List<CostPart> parts = sa.getPayCosts().getCostParts();
        return parts.size() == 1 && parts.get(0) instanceof CostDiscard && "1".equals(parts.get(0).getAmount())
                && "Card".equals(parts.get(0).getType());
    }
}
