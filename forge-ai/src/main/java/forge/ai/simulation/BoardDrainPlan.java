package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.ai.RunawayLoop;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;

/**
 * Sacrifices the whole board when that kills every opponent: a free sacrifice outlet (Carrion Feeder), what costs the opponents
 * life with each creature that dies (Zulaport Cutthroat), and enough creatures. If one card is missing for it, that card is cast,
 * or searched for with a tutor that leaves the mana to cast it.
 */
final class BoardDrainPlan {
    private BoardDrainPlan() {
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final List<Card> fodder = fodder(ai);
        if (fodder.isEmpty()) {
            return null;
        }
        final SpellAbility outlet = outlet(ai, null, fodder);
        if (outlet != null) {
            fodder.removeIf(c -> !RecursionLoopPlan.isFreeOutlet(ai, outlet, c));
            for (final SpellAbility sa : candidates) {
                if (sa == null || !sa.getHostCard().equals(outlet.getHostCard()) || !RecursionLoopPlan.isFreeOutlet(ai, sa, fodder.get(0))
                        || RunawayLoop.exceeded(sa, LoopRunner.MAX_ACTIVATIONS)) {
                    continue;
                }
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                SacMarks.mark(fodder.get(0));
                if (sa.isManaAbility()) {
                    sa.getManaPart().setExpressChoice(fodder.get(0).getColor());
                }
                RecursionLoopPlan.aimAtTheWeakest(ai, sa);
                if (approve.test(sa)) {
                    VetoLog.note(ai, "board-drain | " + sa.getHostCard().getName() + " takes " + fodder.get(0).getName());
                    return sa;
                }
            }
            return null;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai);
        for (final SpellAbility sa : candidates) {
            if (sa != null && sa.isSpell() && ai.equals(sa.getHostCard().getController()) && finishes(ai, sa.getHostCard(), mana, fodder)) {
                sa.setActivatingPlayer(ai);
                if (approve.test(CatalogPlan.withoutX(sa))) {
                    VetoLog.note(ai, "board-drain | " + sa.getHostCard().getName());
                    return sa;
                }
            }
        }
        final Card found = missing(ai, ai.getCardsIn(ZoneType.Library));
        return found == null ? null : CatalogPlan.castTutorNow(ai, found, candidates, approve);
    }

    /** The card that makes the board lethal and that the AI can pay for, or null. */
    static Card missing(final Player ai, final Iterable<Card> pool) {
        final List<Card> fodder = fodder(ai);
        if (fodder.isEmpty() || outlet(ai, null, fodder) != null) {
            return null;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai);
        Card best = null;
        for (final Card c : pool) {
            if ((best == null || c.getCMC() < best.getCMC()) && finishes(ai, c, mana, fodder)) {
                best = c;
            }
        }
        return best;
    }

    private static boolean finishes(final Player ai, final Card c, final int mana, final List<Card> fodder) {
        return c.isPermanent() && !c.isLand() && c.getCMC() <= mana && outlet(ai, c, fodder) != null;
    }

    /** The creatures that can go, the least useful first: not those that drain or double the drain. */
    private static List<Card> fodder(final Player ai) {
        final List<Card> result = new ArrayList<>();
        for (final Card c : ai.getCreaturesInPlay()) {
            if (!ReturnerLoopPlan.isDrain(c) && !doubles(c) && c.canBeSacrificedBy(null, false)) {
                result.add(c);
            }
        }
        result.sort(Comparator.comparing((Card c) -> !c.isToken()).thenComparingInt(Card::getCMC));
        return result;
    }

    private static boolean doubles(final Card c) {
        for (final StaticAbility st : c.getStaticAbilities()) {
            if (st.checkMode(StaticAbilityMode.Panharmonicon)) {
                return true;
            }
        }
        return false;
    }

    /** The outlet, in play or on the card to come, with which the drains kill every opponent; the one that costs the least life. */
    private static SpellAbility outlet(final Player ai, final Card toCome, final List<Card> fodder) {
        final List<Card> hosts = new ArrayList<>(ai.getCardsIn(ZoneType.Battlefield));
        if (toCome != null) {
            hosts.add(toCome);
        }
        SpellAbility best = null;
        int bestLife = Integer.MIN_VALUE;
        for (final Card host : hosts) {
            for (final SpellAbility sa : host.getAllSpellAbilities()) {
                int count = 0;
                Card first = null;
                for (final Card c : fodder) {
                    if (c != host && RecursionLoopPlan.sacrificesForFree(ai, sa, c)) {
                        first = first == null ? c : first;
                        count++;
                    }
                }
                if (first == null) {
                    continue;
                }
                final RecursionLoopPlan.Round round = RecursionLoopPlan.round(ai, sa, first, toCome);
                if (round.life < 0) {
                    count = Math.min(count, (ai.getLife() - 1) / -round.life);
                }
                if (round.life > bestLife && kills(ai, count, round)) {
                    best = sa;
                    bestLife = round.life;
                }
            }
        }
        return best;
    }

    private static boolean kills(final Player ai, final int count, final RecursionLoopPlan.Round round) {
        int left = 0;
        for (final Player opp : ai.getOpponents()) {
            left += Math.max(0, opp.getLife() - count * (round.drain - round.aimed));
        }
        return count > 0 && left <= count * round.aimed;
    }
}
