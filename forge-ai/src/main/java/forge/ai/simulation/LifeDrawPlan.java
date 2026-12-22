package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostPayLife;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Pays life for cards (Griselbrand) in a deck with a plan, see {@link PlayPoints}: before anything else is cast, as long as the life
 * lasts, and in response to removal. The rollouts do not see what a combo deck does with fourteen new cards, and what is discarded
 * at the end of the turn is no loss for a deck that plays from its graveyard. The creature that does it comes into play from
 * the graveyard: what buries it (Entomb), what returns it (Reanimate), and a tutor for the half that is missing.
 */
final class LifeDrawPlan {
    /** Fewer cards for life are left to the rollouts. */
    private static final int CARDS = 3;
    private static final int LIBRARY_LEFT = 25;
    /** The most cards in hand to draw to, with mana to cast some of them and without. */
    private static final int HAND = 30;
    private static final int HAND_WITHOUT_MANA = 14;
    private static final int MANA = 2;
    /** Life for Reanimate and the first cards. */
    private static final int LIFE_TO_START = 23;
    private static final int RETURN_COST = 3;

    private LifeDrawPlan() {
    }

    static SpellAbility next(final Player ai, final Iterable<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (PlayPoints.of(ai) == null) {
            return null;
        }
        for (final SpellAbility sa : candidates) {
            if (sa == null || !sa.isActivatedAbility() || !ai.equals(sa.getHostCard().getController())
                    || sa.getPayCosts() == null || !sa.getPayCosts().hasOnlySpecificCostType(CostPayLife.class)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final int cards = cards(sa);
            if (cards >= CARDS && wanted(ai, life(sa), cards) && approve.test(sa)) {
                VetoLog.note(ai, "life-draw | " + sa.getHostCard().getName());
                return sa;
            }
        }
        return null;
    }

    /** The opponent's spell or ability on the stack aims at the card: the cards are drawn while it is still there. */
    static SpellAbility response(final Player ai, final SpellAbility top, final Predicate<SpellAbility> approve) {
        for (SpellAbility sa = top; sa != null; sa = sa.getSubAbility()) {
            if (sa.usesTargeting() && sa.getApi() != ApiType.Counter) {
                for (final Card c : sa.getTargets().getTargetCards()) {
                    if (ai.equals(c.getController()) && c.isInPlay()) {
                        final SpellAbility draw = next(ai, c.getSpellAbilities(), approve);
                        if (draw != null) {
                            return draw;
                        }
                    }
                }
            }
        }
        return null;
    }

    static boolean wanted(final Player ai, final int life, final int cards) {
        final int after = ai.getLife() - life - cards * CatalogPlan.lifePerDraw(ai);
        // several opponents rarely all attack the same player
        final int threat = ActivationGuard.nextTurnThreat(ai) / Math.max(1, ai.getOpponents().size());
        final int most = ComputerUtilMana.getAvailableManaEstimate(ai) >= MANA ? HAND : HAND_WITHOUT_MANA;
        return after >= Math.max(LifeDrawGuard.LIFE_FLOOR, threat + 5)
                && ai.getCardsIn(ZoneType.Library).size() >= cards + LIBRARY_LEFT
                && ai.getCardsIn(ZoneType.Hand).size() + cards <= most;
    }

    // ------------------------------------------------------------------------------------------------ into play

    /** The next spell on the way to bring the creature back, or null. */
    static SpellAbility bringBack(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (!wantsCreature(ai)) {
            return null;
        }
        final List<SpellAbility> spells = new ArrayList<>();
        for (final SpellAbility sa : candidates) {
            if (sa != null && sa.isSpell() && ai.equals(sa.getHostCard().getController())) {
                sa.setActivatingPlayer(ai);
                spells.add(sa);
            }
        }
        spells.sort(Comparator.comparingInt(sa -> sa.getHostCard().getCMC()));
        final Card buried = creature(ai.getCardsIn(ZoneType.Graveyard));
        for (final SpellAbility sa : spells) {
            if ((buried != null ? returns(sa.getHostCard()) && aim(ai, sa, buried)
                    : has(ai, LifeDrawPlan::returns) && buries(ai, sa.getHostCard())) && approve.test(sa)) {
                VetoLog.note(ai, "life-draw | " + sa.getHostCard().getName());
                return sa;
            }
        }
        final Card half = missing(ai, ai.getCardsIn(ZoneType.Library));
        return half == null ? null : CatalogPlan.castTutorFor(ai, half, candidates, approve);
    }

    /** The cheapest card of the pool that is the missing half, or null if both or none are there. */
    static Card missing(final Player ai, final Iterable<Card> pool) {
        if (!wantsCreature(ai)) {
            return null;
        }
        final boolean buried = creature(ai.getCardsIn(ZoneType.Graveyard)) != null || has(ai, c -> buries(ai, c));
        final boolean way = has(ai, LifeDrawPlan::returns);
        if (buried == way) {
            return null;
        }
        Card best = null;
        for (final Card c : pool) {
            if ((buried ? returns(c) : buries(ai, c)) && (best == null || c.getCMC() < best.getCMC())) {
                best = c;
            }
        }
        return best;
    }

    /** The creature, if the pool of a search for the graveyard has it and it can come back. */
    static Card toBury(final Player ai, final Iterable<Card> pool) {
        return wantsCreature(ai) && creature(ai.getCardsIn(ZoneType.Graveyard)) == null && has(ai, LifeDrawPlan::returns) ? creature(pool) : null;
    }

    /** Whether the creature is in the hand, and not in the graveyard yet, where a cheap spell of the hand could bring it back. */
    static boolean waitsInHand(final Player ai) {
        return wantsCreature(ai) && creature(ai.getCardsIn(ZoneType.Hand)) != null
                && creature(ai.getCardsIn(ZoneType.Graveyard)) == null && has(ai, LifeDrawPlan::returns);
    }

    private static boolean wantsCreature(final Player ai) {
        return PlayPoints.of(ai) != null && creature(ai.getCreaturesInPlay()) == null && ai.getLife() >= LIFE_TO_START;
    }

    private static Card creature(final Iterable<Card> cards) {
        for (final Card c : cards) {
            if (c.isCreature()) {
                for (final SpellAbility sa : c.getSpellAbilities()) {
                    if (sa.isActivatedAbility() && sa.getPayCosts().hasOnlySpecificCostType(CostPayLife.class) && cards(sa) >= CARDS) {
                        return c;
                    }
                }
            }
        }
        return null;
    }

    private static boolean has(final Player ai, final Predicate<Card> kind) {
        return ai.getCardsIn(ZoneType.Hand).stream().anyMatch(kind);
    }

    /** A cheap spell that returns one creature. */
    private static boolean returns(final Card c) {
        return c.getCMC() <= RETURN_COST && ComboPlan.isReanimationSpell(c)
                && c.getSpellAbilities().stream().noneMatch(sa -> "2".equals(sa.getParam("TargetMin"))); // Victimize
    }

    /** A spell that puts the creature from the library into the graveyard. */
    private static boolean buries(final Player ai, final Card c) {
        final Card creature = creature(ai.getCardsIn(ZoneType.Library));
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (creature != null && sa.isSpell() && sa.getApi() == ApiType.ChangeZone && "Library".equals(sa.getParam("Origin"))
                    && "Graveyard".equals(sa.getParam("Destination"))
                    && creature.isValid(sa.getParamOrDefault("ChangeType", "Card").split(","), ai, c, sa)) {
                return true;
            }
        }
        return false;
    }

    private static boolean aim(final Player ai, final SpellAbility sa, final Card creature) {
        if (!sa.usesTargeting()) {
            return sa.getHostCard().isPermanent(); // Necromancy: its trigger is aimed later
        }
        sa.resetTargets();
        return sa.canTarget(creature) && sa.getTargets().add(creature);
    }

    // ------------------------------------------------------------------------------------------------ the ability

    private static int life(final SpellAbility sa) {
        return sa.getPayCosts().getCostPartByType(CostPayLife.class).getAbilityAmount(sa);
    }

    private static int cards(final SpellAbility sa) {
        return sa.getApi() == ApiType.Draw && sa.getSubAbility() == null
                ? AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("NumCards", "1"), sa) : 0;
    }
}
