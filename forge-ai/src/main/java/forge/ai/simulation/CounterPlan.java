package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostExile;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * What a deck with a plan counters. Its counterspells are few and are for what wins or loses the game: a spell that completes a
 * combo, a big creature from the graveyard, a wipe, and what is aimed at its own pieces. One that takes more than its mana
 * (Force of Will: a second card, Pact of Negation: the next turn) is for nothing else; the others also stop a tutor or a big spell.
 */
public final class CounterPlan {
    private static final int BIG_CREATURE = 6;
    private static final int BIG_SPELL = 5;
    private static final int BOARD = 3;

    private CounterPlan() {
    }

    /** Whether the counterspell should be kept for something better than the spell on top of the stack. */
    public static boolean wasted(final Player ai, final SpellAbility sa) {
        if (sa.getApi() != ApiType.Counter || !sa.isSpell() || PlayPoints.of(ai) == null || ai.getGame().getStack().isEmpty()) {
            return false;
        }
        final SpellAbility top = ai.getGame().getStack().peekAbility();
        return top != null && top.isSpell() && ai.getOpponents().contains(top.getActivatingPlayer()) && !matters(ai, top)
                && (isDear(sa) || !(CatalogPlan.search(top) != null || top.getHostCard().getCMC() >= BIG_SPELL));
    }

    /**
     * Whether a removal spell should be kept, in a deck with a plan: it is aimed at nothing that matters, or there is nothing
     * else to aim it at, and the AI is not about to die.
     */
    public static boolean wastedRemoval(final Player ai, final SpellAbility sa) {
        if (!sa.isSpell() || !sa.usesTargeting() || !removes(sa) || PlayPoints.of(ai) == null || ExileLoopPlan.inDanger(ai)) {
            return false;
        }
        final List<Card> targets = new ArrayList<>();
        sa.getTargets().getTargetCards().forEach(targets::add);
        if (targets.isEmpty()) {
            for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
                if (sa.canTarget(c)) {
                    targets.add(c);
                }
            }
        }
        for (final Card c : targets) {
            if (!ai.getOpponents().contains(c.getController()) || c.getCMC() >= BIG_SPELL || isKey(c.getController(), c)
                    || ReturnerLoopPlan.isDrain(c)) {
                return false;
            }
        }
        return !targets.isEmpty();
    }

    private static boolean removes(final SpellAbility sa) {
        return sa.getApi() == ApiType.Destroy || sa.getApi() == ApiType.ChangeZone && "Battlefield".equals(sa.getParam("Origin"))
                || sa.getApi() == ApiType.Pump && sa.getParamOrDefault("NumDef", "").startsWith("-");
    }

    private static boolean isDear(final SpellAbility sa) {
        return sa.getPayCosts().hasSpecificCostType(CostExile.class) || sa.getHostCard().getCMC() == 0;
    }

    private static boolean matters(final Player ai, final SpellAbility top) {
        final Card host = top.getHostCard();
        final Player caster = top.getActivatingPlayer();
        if (MassRemoval.isWipe(top)) {
            return ai.getCreaturesInPlay().size() >= BOARD;
        }
        for (SpellAbility part = top; part != null; part = part.getSubAbility()) {
            for (final Card c : part.getTargets().getTargetCards()) {
                if (c.isInZone(ZoneType.Graveyard) ? c.isCreature() && c.getCMC() >= BIG_CREATURE : ai.equals(c.getController()) && isKey(ai, c)) {
                    return true;
                }
            }
            for (final SpellAbility spell : part.getTargets().getTargetSpells()) {
                final Card own = spell.getHostCard();
                if (ai.equals(spell.getActivatingPlayer())
                        && (isKey(ai, own) || own.getCMC() >= BIG_SPELL || CatalogPlan.search(spell) != null || exilesFor(ai, spell))) {
                    return true;
                }
            }
        }
        return CatalogPlan.completes(caster, host) || ExileLoopPlan.isRingFor(caster, host);
    }

    /** Flickering the commander is what Abdel's deck does. */
    private static boolean exilesFor(final Player ai, final SpellAbility spell) {
        return spell.getTargets().getTargetCards().stream().anyMatch(c -> c.isCommander() && ai.equals(c.getController()));
    }

    private static boolean isKey(final Player ai, final Card c) {
        return c.isCommander() || CatalogPlan.isPiece(ai, c) || ExileLoopPlan.isRingFor(ai, c);
    }
}
