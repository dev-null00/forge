package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.RunawayLoop;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;

/**
 * Two creatures that return a creature from the graveyard as they enter (Karmic Guide, Sister Hospitaller, Metamorphosis
 * Fanatic), called returners here, with a free sacrifice outlet. One enters and aims at the other; with that trigger on the
 * stack it is sacrificed, so that the other finds it in the graveyard. The loop goes on while the outlet mills or makes
 * Treasures, or something in play drains.
 */
public final class ReturnerLoopPlan {
    private static final int TREASURES = 12;
    private static final int LIFE_LEFT = 5;

    private ReturnerLoopPlan() {
    }

    private static boolean returnsACreature(final SpellAbility sa) {
        return sa != null && sa.getApi() == ApiType.ChangeZone && "Graveyard".equals(sa.getParam("Origin"))
                && "Battlefield".equals(sa.getParam("Destination")) && sa.usesTargeting();
    }

    /** The trigger with which the creature returns another one as it enters, or null. */
    private static SpellAbility trigger(final Card c) {
        if (c.isCreature() && !c.isToken()) {
            for (final Trigger t : c.getTriggers()) {
                if (t.getMode() == TriggerType.ChangesZone && "Card.Self".equals(t.getParam("ValidCard"))
                        && "Battlefield".equals(t.getParam("Destination")) && returnsACreature(t.ensureAbility())) {
                    return t.ensureAbility();
                }
            }
        }
        return null;
    }

    private static boolean returns(final Player ai, final Card returner, final Card other) {
        final SpellAbility sa = trigger(returner);
        return sa != null && other.isValid(sa.getTargetRestrictions().getValidTgts(), ai, returner, sa);
    }

    static boolean isReturner(final Card c) {
        return trigger(c) != null;
    }

    /** The returner in the graveyard that makes the loop with this one, or null. */
    private static Card partner(final Player ai, final Card returner) {
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (c != returner && returns(ai, c, returner) && returns(ai, returner, c)) {
                return c;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ the outlet

    private static boolean isWorthIt(final Player ai, final SpellAbility outlet, final Card creature) {
        if (!RecursionLoopPlan.isFreeOutlet(ai, outlet, creature)
                || RunawayLoop.exceeded(outlet, LoopRunner.MAX_ACTIVATIONS)) {
            return false;
        }
        if (outlet.getApi() == ApiType.Mill && millTarget(ai) != null || RecursionLoopPlan.drains(ai, outlet, creature)) {
            return true;
        }
        final long treasures = ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Treasure Token")).count();
        return outlet.getApi() == ApiType.Token && treasures < TREASURES && ai.getLife() > LIFE_LEFT;
    }

    private static Player millTarget(final Player ai) {
        for (final Player opp : ai.getOpponents()) {
            if (!opp.getCardsIn(ZoneType.Library).isEmpty()) {
                return opp;
            }
        }
        return null;
    }

    private static SpellAbility outlet(final Player ai, final Card creature) {
        SpellAbility best = null;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                sa.setActivatingPlayer(ai);
                if (isWorthIt(ai, sa, creature) && (best == null || sa.getApi() == ApiType.Mill)) {
                    best = sa;
                }
            }
        }
        return best;
    }

    /** With the trigger of a returner on the stack: the sacrifice of that returner. */
    public static SpellAbility response(final Player ai, final SpellAbility top, final Predicate<SpellAbility> approve) {
        final SpellAbility sa = top instanceof WrappedAbility w ? w.getWrappedAbility() : top;
        if (!top.isTrigger() || ai.getGame().isSimulationCopy() || !returnsACreature(sa)) {
            return null;
        }
        final Card returner = byId(ai.getCreaturesInPlay(), sa.getHostCard());
        final Card next = top.getTargetCard();
        if (returner == null || next == null || !returns(ai, returner, next) || !returns(ai, next, returner)) {
            return null;
        }
        final SpellAbility outlet = outlet(ai, returner);
        if (outlet == null) {
            return null;
        }
        outlet.resetTargets();
        if (outlet.usesTargeting()) {
            outlet.getTargets().add(millTarget(ai));
        }
        SacMarks.mark(returner);
        if (!approve.test(outlet)) {
            SacMarks.restore(ai);
            return null;
        }
        VetoLog.note(ai, "returner-loop | " + outlet.getHostCard().getName() + " takes " + returner.getName());
        return outlet;
    }

    private static Card byId(final Iterable<Card> cards, final Card card) {
        for (final Card c : cards) {
            if (c.equals(card)) {
                return c;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ the start

    /** Aims a trigger that returns a creature at the returner that starts the loop or goes on with it. @return whether it did */
    public static boolean aim(final Player ai, final SpellAbility trigger) {
        final SpellAbility sa = trigger instanceof WrappedAbility w ? w.getWrappedAbility() : trigger;
        if (!returnsACreature(sa) || ai.getGame().isSimulationCopy()) {
            return false;
        }
        final Card host = sa.getHostCard();
        final Card target = !isReturner(host) ? start(ai) : outlet(ai, host) != null ? partner(ai, host) : null;
        if (target == null || !sa.canTarget(target)) {
            return false;
        }
        sa.resetTargets();
        return sa.getTargets().add(target);
    }

    /** The returner in the graveyard to bring back first, or null if no loop would follow. */
    private static Card start(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (isReturner(c) && partner(ai, c) != null && outlet(ai, c) != null) {
                return c;
            }
        }
        return null;
    }

    /** The spell that starts the loop: a returner from the hand, or one that brings a returner back. */
    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final Card start = start(ai);
        for (final SpellAbility sa : candidates) {
            final Card host = sa == null || !sa.isSpell() ? null : sa.getHostCard();
            if (host == null || !ai.equals(host.getController())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (isReturner(host)) {
                if (partner(ai, host) == null || outlet(ai, host) == null) {
                    continue;
                }
            } else if (start != null && (returnsACreature(sa) || sa.getApi() == ApiType.Attach) && sa.canTarget(start)) {
                sa.resetTargets();
                sa.getTargets().add(start);
            } else if (start == null || host.getTriggers().stream().noneMatch(t -> returnsACreature(t.ensureAbility()))) {
                continue; // Necromancy returns the creature with a trigger, see aim
            }
            if (approve.test(sa)) {
                VetoLog.note(ai, "returner-loop | starts with " + host.getName());
                return sa;
            }
        }
        return null;
    }

    /** What a search for the graveyard takes when an outlet is there: the returners that are missing. Null for no opinion. */
    public static Card bury(final Player ai, final Iterable<Card> pool) {
        final List<Card> have = new ArrayList<>();
        for (final Card c : ai.getCardsIn(List.of(ZoneType.Graveyard, ZoneType.Hand))) {
            if (isReturner(c)) {
                have.add(c);
            }
        }
        for (final Card c : pool) {
            if (have.size() < 2 && isReturner(c) && have.stream().noneMatch(h -> h.getName().equals(c.getName()))
                    && hasOutlet(ai, c)) {
                return c;
            }
        }
        return null;
    }

    private static boolean hasOutlet(final Player ai, final Card creature) {
        return outlet(ai, creature) != null || ai.getCardsIn(ZoneType.Hand).stream().anyMatch(c -> c.getSpellAbilities().stream()
                .anyMatch(sa -> (sa.getApi() == ApiType.Mill || sa.getApi() == ApiType.Token)
                        && RecursionLoopPlan.sacrificesForFree(ai, sa, creature)));
    }
}
