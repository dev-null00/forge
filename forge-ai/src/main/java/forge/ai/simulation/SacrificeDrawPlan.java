package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostSacrifice;
import forge.game.cost.CostTap;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * Turns the creatures that a deck with a plan, see {@link PlayPoints}, does not need into cards: Yawgmoth, Priest of Forgotten Gods,
 * Skullclamp on a creature that dies of it. The rollouts count the creature that is gone, not the piece that the card can be.
 */
final class SacrificeDrawPlan {
    private static final int LIBRARY_LEFT = 25;
    private static final int LIFE_LEFT = 12;

    private SacrificeDrawPlan() {
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (PlayPoints.of(ai) == null || ai.getCardsIn(ZoneType.Library).size() <= LIBRARY_LEFT || CatalogPlan.lifePerDraw(ai) > 0
                || ai.getLife() - ActivationGuard.nextTurnThreat(ai) / Math.max(1, ai.getOpponents().size()) <= LIFE_LEFT) {
            return null;
        }
        final List<Card> spare = spare(ai);
        for (final SpellAbility sa : spare.isEmpty() ? List.<SpellAbility>of() : candidates) {
            if (sa == null || !sa.isActivatedAbility() || !ai.equals(sa.getHostCard().getController())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            SacMarks.restore(ai);
            if ((equips(ai, sa, spare) || sacrifices(ai, sa, spare)) && approve.test(sa)) {
                VetoLog.note(ai, "sacrifice-draw | " + sa.getHostCard().getName());
                return sa;
            }
        }
        return null;
    }

    /** Tokens, and creatures that do something as they die or come back; no pieces of a combo. */
    private static List<Card> spare(final Player ai) {
        final List<Card> result = new ArrayList<>();
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.canBeSacrificedBy(null, false) && !c.isCommander() && c.getManaAbilities().isEmpty()
                    && (c.isToken() || !CatalogPlan.isPiece(ai, c) && !ReturnerLoopPlan.isDrain(c) && (RecursionLoopPlan.comesBack(c) || leavesSomething(c)))) {
                result.add(c);
            }
        }
        result.sort(Comparator.comparing((Card c) -> c.isToken()).thenComparingInt(Card::getNetPower));
        return result;
    }

    private static boolean leavesSomething(final Card c) {
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Card.Self".equals(t.getParam("ValidCard"))
                    && "Battlefield".equals(t.getParam("Origin")) && t.ensureAbility() != null && t.ensureAbility().getApi() == ApiType.Token) {
                return true;
            }
        }
        return false;
    }

    private static boolean equips(final Player ai, final SpellAbility sa, final List<Card> spare) {
        if (!sa.isEquip() || !sa.getHostCard().getName().equals("Skullclamp") || ComputerUtilMana.getAvailableManaEstimate(ai) < 1) {
            return false;
        }
        for (final Card c : spare) {
            if (c.getNetToughness() == 1 && sa.canTarget(c)) {
                return sa.getTargets().add(c);
            }
        }
        return false;
    }

    /** Whether it costs spare creatures, and at most tapping and life beside them, and draws. They are marked for the cost. */
    private static boolean sacrifices(final Player ai, final SpellAbility sa, final List<Card> spare) {
        if (sa.getPayCosts() == null || !draws(sa)) {
            return false;
        }
        CostSacrifice sacrifice = null;
        for (final CostPart part : sa.getPayCosts().getCostParts()) {
            if (part instanceof CostSacrifice && !part.payCostFromSource()) {
                sacrifice = (CostSacrifice) part;
            } else if (!(part instanceof CostTap) && !(part instanceof CostPayLife)) {
                return false;
            }
        }
        if (sacrifice == null || sacrifice.convertAmount() == null) {
            return false;
        }
        int left = sacrifice.convertAmount();
        for (final Card c : spare) {
            if (left > 0 && c != sa.getHostCard() && c.isValid(sacrifice.getType().split(";"), ai, sa.getHostCard(), sa)) {
                SacMarks.mark(c);
                left--;
            }
        }
        if (left > 0) {
            return false;
        }
        for (final Player opp : ai.getOpponents()) {
            if (sa.usesTargeting() && sa.canTarget(opp)) {
                sa.getTargets().add(opp);
            }
        }
        RecursionLoopPlan.aimAtTheWeakest(ai, sa);
        return true;
    }

    private static boolean draws(final SpellAbility first) {
        for (SpellAbility sa = first; sa != null; sa = sa.getSubAbility()) {
            if (sa.getApi() == ApiType.Draw) {
                return true;
            }
        }
        return false;
    }
}
