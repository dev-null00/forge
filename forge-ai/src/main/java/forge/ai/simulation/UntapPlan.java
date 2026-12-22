package forge.ai.simulation;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostTap;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Untaps a land for more mana (Arbor Elf, Formidable Speaker with Gaea's Cradle) in a deck with a plan, when a card can then be
 * cast that could not before. The payment of costs only knows abilities that make mana themselves.
 */
final class UntapPlan {
    private UntapPlan() {
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (PlayPoints.of(ai) == null) {
            return null;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai);
        for (final SpellAbility sa : candidates) {
            if (sa == null || !sa.isActivatedAbility() || sa.getApi() != ApiType.Untap || !sa.usesTargeting() || sa.getMaxTargets() != 1
                    || !ai.equals(sa.getHostCard().getController()) || sa.getPayCosts() == null
                    || !sa.getPayCosts().hasSpecificCostType(CostTap.class)
                    || !sa.getPayCosts().getCostParts().stream().allMatch(p -> p instanceof CostTap || p instanceof CostPartMana)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final int cost = sa.getPayCosts().getTotalMana().getCMC();
            sa.resetTargets();
            Card best = null;
            int most = cost;
            for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
                if (c.isTapped() && !c.isSick() && sa.canTarget(c) && makes(ai, c) > most) {
                    best = c;
                    most = makes(ai, c);
                }
            }
            if (best != null && castable(ai, mana, mana - cost + most) && sa.getTargets().add(best) && approve.test(sa)) {
                VetoLog.note(ai, "untap | " + best.getName());
                return sa;
            }
        }
        return null;
    }

    private static int makes(final Player ai, final Card c) {
        int most = 0;
        for (final SpellAbility sa : c.getManaAbilities()) {
            sa.setActivatingPlayer(ai);
            most = Math.max(most, sa.amountOfManaGenerated(true));
        }
        return most;
    }

    /** Whether a card costs more than there is now, but not more than there will be. */
    private static boolean castable(final Player ai, final int now, final int then) {
        return ai.getCardsIn(List.of(ZoneType.Hand, ZoneType.Command)).stream().anyMatch(c -> !c.isLand()
                && (c.isInZone(ZoneType.Hand) || c.isCommander() && ai.getCommanderCast(c) == 0) && c.getCMC() > now && c.getCMC() <= then);
    }
}
