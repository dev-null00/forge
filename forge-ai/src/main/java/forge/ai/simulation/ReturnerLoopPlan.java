package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilMana;
import forge.ai.RunawayLoop;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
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
    private static final int LIBRARY_LEFT = 20;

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
                || RunawayLoop.exceeded(outlet, LoopRunner.MAX_ACTIVATIONS)
                || ai.getCardsIn(ZoneType.Library).size() <= LIBRARY_LEFT && millsItself(ai)) {
            return false;
        }
        if (outlet.getApi() == ApiType.Mill && millTarget(ai) != null || RecursionLoopPlan.drains(ai, outlet, creature)) {
            return true;
        }
        final long treasures = ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Treasure Token")).count();
        return outlet.getApi() == ApiType.Token && treasures < TREASURES && ai.getLife() > LIFE_LEFT;
    }

    /** Whether the AI's library shrinks with each creature that enters (Liliana the Repentant). */
    private static boolean millsItself(final Player ai) {
        return ai.getCardsIn(ZoneType.Battlefield).stream().flatMap(c -> c.getTriggers().stream()).anyMatch(t ->
                t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))
                        && !"Card.Self".equals(t.getParam("ValidCard")) && t.ensureAbility() != null
                        && (t.ensureAbility().getApi() == ApiType.Mill || t.ensureAbility().getApi() == ApiType.Draw));
    }

    /** Whether each creature that dies costs the opponents life with this card in play (Syr Konrad, the Grim). */
    static boolean isDrain(final Card c) {
        return c.isPermanent() && c.getTriggers().stream().anyMatch(t -> t.getMode() == TriggerType.ChangesZone
                && "Battlefield".equals(t.getParam("Origin")) && "Graveyard".equals(t.getParam("Destination"))
                && t.getParamOrDefault("ValidCard", "").contains("Creature") && t.ensureAbility() != null
                && (t.ensureAbility().getApi() == ApiType.LoseLife || t.ensureAbility().getApi() == ApiType.DealDamage)
                && (t.ensureAbility().usesTargeting() || t.ensureAbility().getParamOrDefault("Defined", "").contains("Opponent")));
    }

    /** Whether the loop is there but only makes Treasures: an outlet that doesn't mill, and nothing that drains. */
    private static boolean needsDrain(final Player ai) {
        final List<Card> returners = returners(ai, List.of(ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Hand));
        if (returners.size() < 2 || ai.getCardsIn(ZoneType.Battlefield).stream().anyMatch(ReturnerLoopPlan::isDrain)) {
            return false;
        }
        boolean outlet = false;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (RecursionLoopPlan.isFreeOutlet(ai, sa, returners.get(0))) {
                    if (sa.getApi() == ApiType.Mill) {
                        return false;
                    }
                    outlet = true;
                }
            }
        }
        return outlet;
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
        final SpellAbility outlet = sacrifice(ai, returner, approve);
        if (outlet != null) {
            VetoLog.note(ai, "returner-loop | " + outlet.getHostCard().getName() + " takes " + returner.getName());
        }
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
        Card target = !isReturner(host) ? start(ai, sa::canTarget) : outlet(ai, host) != null ? partner(ai, host) : null;
        target = target == null ? deadOutlet(ai) : target;
        if (target == null && needsDrain(ai)) {
            target = ai.getCardsIn(ZoneType.Graveyard).stream().filter(c -> c.isCreature() && isDrain(c)).findFirst().orElse(null);
        }
        if (target == null || !sa.canTarget(target)) {
            return false;
        }
        sa.resetTargets();
        return sa.getTargets().add(target);
    }

    /** The returner in the graveyard to bring back first, or null if no loop would follow. */
    private static Card start(final Player ai) {
        return start(ai, c -> true);
    }

    private static Card start(final Player ai, final Predicate<Card> valid) {
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (isReturner(c) && valid.test(c) && partner(ai, c) != null && outlet(ai, c) != null) {
                return c;
            }
        }
        return null;
    }

    /** The spell that starts the loop: a returner from the hand, or one that brings a returner back. */
    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (needsDrain(ai)) {
            for (final SpellAbility sa : candidates) {
                if (sa != null && sa.isSpell() && ai.equals(sa.getHostCard().getController()) && isDrain(sa.getHostCard())) {
                    sa.setActivatingPlayer(ai);
                    if (approve.test(sa)) {
                        VetoLog.note(ai, "returner-loop | first " + sa.getHostCard().getName());
                        return sa;
                    }
                }
            }
        }
        Card start = start(ai);
        if (start == null && ai.getCardsIn(ZoneType.Hand).stream().filter(c -> isReturner(c) || isStarter(c)).count() > 1) {
            start = deadOutlet(ai); // first the outlet, then the loop
        }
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
            } else if (start == null || !isStarter(host) || sa.usesTargeting()) {
                continue; // Necromancy returns the creature with a trigger, see aim, Incarnation Technique see toReturn
            }
            if (approve.test(sa)) {
                VetoLog.note(ai, "returner-loop | starts with " + host.getName());
                return sa;
            }
        }
        final SpellAbility two = victimize(ai, candidates, approve);
        if (two != null) {
            return two;
        }
        final SpellAbility leaves = start == null ? null : leaves(ai, approve);
        return leaves != null ? leaves : prepare(ai, candidates, approve);
    }

    /**
     * Victimize starts the loop alone: it brings back one returner, and the outlet if that is in the graveyard too. The other
     * returner is in the graveyard already, or is the creature that is sacrificed, see {@link #fodder}.
     */
    private static SpellAbility victimize(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        for (final SpellAbility sa : candidates) {
            final SpellAbility rise = sa == null || !sa.isSpell() ? null : returnsTwo(sa);
            if (rise == null || !ai.equals(sa.getHostCard().getController())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final CardCollection dead = CardLists.filter(ai.getCardsIn(ZoneType.Graveyard), Card::isCreature);
            for (final Card first : CardLists.filter(dead, ReturnerLoopPlan::isReturner)) {
                final Card buried = partner(ai, first);
                if (buried == null ? ai.getCreaturesInPlay().stream().noneMatch(c -> pair(ai, c, first))
                        : ai.getCreaturesInPlay().stream().allMatch(c -> isOutlet(ai, c, first))) {
                    continue; // no other returner, or nothing to sacrifice
                }
                final CardCollection seconds = CardLists.filter(dead, c -> c != first && c != buried
                        && (outlet(ai, first) != null || isOutlet(ai, c, first)));
                final Card second = ComputerUtilCard.getBestCreatureAI(seconds);
                if (second != null) {
                    rise.resetTargets();
                    if (rise.canTarget(first) && rise.getTargets().add(first) && rise.canTarget(second) && rise.getTargets().add(second)
                            && approve.test(sa)) {
                        VetoLog.note(ai, "returner-loop | starts with " + sa.getHostCard().getName());
                        return sa;
                    }
                    rise.resetTargets();
                }
            }
        }
        return null;
    }

    private static SpellAbility returnsTwo(final SpellAbility spell) {
        final SpellAbility sub = spell.getApi() == ApiType.Sacrifice ? spell.getSubAbility() : null;
        return returnsACreature(sub) && "2".equals(sub.getParam("TargetMin")) ? sub : null;
    }

    /** What Victimize may take: the other returner of the loop if it is in play, and not the outlet while there is something else. */
    public static CardCollectionView fodder(final Player ai, final SpellAbility sa, final CardCollectionView cards) {
        final SpellAbility rise = PlayPoints.of(ai) == null ? null : returnsTwo(sa);
        if (rise == null) {
            return cards;
        }
        for (final Card target : rise.getTargets().getTargetCards()) {
            final CardCollection others = CardLists.filter(cards, c -> pair(ai, c, target));
            if (!others.isEmpty() && partner(ai, target) == null) {
                return others;
            }
        }
        final CardCollection rest = CardLists.filter(cards, c -> !isOutlet(ai, c, c));
        return rest.isEmpty() ? cards : rest;
    }

    /** The sacrifice of a creature that brings back the start of the loop as it leaves (Reveillark): it costs no mana. */
    private static SpellAbility leaves(final Player ai, final Predicate<SpellAbility> approve) {
        for (final Card c : ai.getCreaturesInPlay()) {
            for (final Trigger t : c.getTriggers()) {
                if (t.getMode() != TriggerType.ChangesZone || !"Card.Self".equals(t.getParam("ValidCard"))
                        || !"Battlefield".equals(t.getParam("Origin")) || !returnsACreature(t.ensureAbility())
                        || start(ai, d -> d.isValid(t.ensureAbility().getTargetRestrictions().getValidTgts(), ai, c, t.ensureAbility())) == null) {
                    continue;
                }
                final SpellAbility outlet = sacrifice(ai, c, approve);
                if (outlet != null) {
                    VetoLog.note(ai, "returner-loop | starts as " + c.getName() + " leaves");
                    return outlet;
                }
            }
        }
        return null;
    }

    /** The outlet, ready to take this creature, or null. */
    private static SpellAbility sacrifice(final Player ai, final Card creature, final Predicate<SpellAbility> approve) {
        final SpellAbility outlet = outlet(ai, creature);
        if (outlet == null) {
            return null;
        }
        outlet.resetTargets();
        if (outlet.usesTargeting()) {
            outlet.getTargets().add(millTarget(ai));
        }
        SacMarks.mark(creature);
        if (approve.test(outlet)) {
            return outlet;
        }
        SacMarks.restore(ai);
        return null;
    }

    /** Whether the AI lets a returner go instead of paying its echo (Karmic Guide): it is as good in the graveyard. */
    public static boolean refusesEcho(final Player ai, final SpellAbility sa) {
        return PlayPoints.of(ai) != null && sa.getApi() == ApiType.Sacrifice && sa.hasParam("Echo") && isReturner(sa.getHostCard());
    }

    /**
     * What has to come before the start, if there is mana for all of it: a search that puts the missing returners into the
     * graveyard, the outlet from the hand, and the sacrifice of a returner in play, so that the other one finds it.
     */
    private static SpellAbility prepare(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final List<Card> inPlay = new ArrayList<>(ai.getCreaturesInPlay());
        inPlay.removeIf(c -> !isReturner(c));
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai);
        for (final SpellAbility entry : candidates) {
            final Card host = entry == null || !entry.isSpell() ? null : entry.getHostCard();
            if (host == null || !ai.equals(host.getController()) || !isReturner(host) && !isStarter(host)) {
                continue;
            }
            final List<Card> others = new ArrayList<>(inPlay);
            others.addAll(ai.getCardsIn(ZoneType.Graveyard));
            for (final Card other : others) {
                final Card first = isReturner(host) ? host : others.stream() // both may be in play: one after the other goes
                        .filter(c -> pair(ai, c, other) && (c.isInZone(ZoneType.Graveyard) || other.isInPlay()))
                        .findFirst().orElse(null);
                if (first == null || !pair(ai, first, other)) {
                    continue;
                }
                final SpellAbility outlet = outlet(ai, other);
                if (outlet == null) {
                    for (final SpellAbility sa : candidates) {
                        if (sa != null && sa.isSpell() && isOutlet(ai, sa.getHostCard(), other)
                                && cost(sa) + cost(entry) <= mana && approve.test(sa)) {
                            VetoLog.note(ai, "returner-loop | first " + sa.getHostCard().getName());
                            return sa;
                        }
                    }
                } else if (other.isInPlay() && ComputerUtilMana.canPayManaCost(entry, ai, 0, false)) {
                    final SpellAbility ready = sacrifice(ai, other, approve);
                    if (ready != null) {
                        VetoLog.note(ai, "returner-loop | " + other.getName() + " goes first");
                        return ready;
                    }
                }
            }
        }
        for (final SpellAbility sa : candidates) {
            if (sa != null && sa.isSpell() && isPile(sa)) {
                sa.setActivatingPlayer(ai);
                final List<Card> pile = missing(ai, ai.getCardsIn(ZoneType.Library));
                if (!pile.isEmpty() && pile.size() <= 2 && approve.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    private static int cost(final SpellAbility sa) {
        return sa.getPayCosts() == null || sa.getPayCosts().getTotalMana() == null ? 0 : sa.getPayCosts().getTotalMana().getCMC();
    }

    private static boolean pair(final Player ai, final Card a, final Card b) {
        return !a.getName().equals(b.getName()) && returns(ai, a, b) && returns(ai, b, a);
    }

    /** Gifts Ungiven: of two cards or fewer, all go to the graveyard. */
    private static boolean isPile(final SpellAbility sa) {
        return sa.getApi() == ApiType.ChangeZone && "4".equals(sa.getParam("ChangeNum")) && sa.hasParam("DifferentNames")
                && "Library".equals(sa.getParam("Destination")) && sa.hasParam("RememberChanged");
    }

    /**
     * The cards of the library that have to be in the graveyard for the loop, with a returner or a reanimation spell in the
     * hand to start it. Empty if nothing is missing, or the hand can't start it.
     */
    private static List<Card> missing(final Player ai, final Iterable<Card> pool) {
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        final List<Card> buried = returners(ai, List.of(ZoneType.Graveyard));
        final List<Card> starts = returners(ai, List.of(ZoneType.Hand));
        final boolean starter = hand.stream().anyMatch(ReturnerLoopPlan::isStarter);
        final List<Card> result = new ArrayList<>();
        if (!starter && starts.isEmpty()) {
            return result;
        }
        Card creature = null;
        final List<Card> ready = new ArrayList<>(starts);
        ready.addAll(starter ? buried : List.of());
        for (final Card a : ready) {
            creature = buried.stream().anyMatch(b -> pair(ai, a, b)) ? a : creature;
        }
        for (final Card a : ready) {
            for (final Card c : pool) {
                if (creature == null && pair(ai, a, c)) {
                    creature = c;
                    result.add(c);
                }
            }
        }
        for (final Card a : creature == null && starter ? pool : List.<Card>of()) {
            for (final Card c : isReturner(a) ? pool : List.<Card>of()) {
                if (creature == null && pair(ai, a, c)) {
                    creature = c;
                    result.add(a);
                    result.add(c);
                }
            }
        }
        if (creature != null && !hasOutlet(ai, creature)) {
            for (final Card c : pool) {
                if (c.isCreature() && isOutlet(ai, c, creature)) {
                    result.add(c);
                    break;
                }
            }
        }
        return result;
    }

    /** Whether the plan chooses for Gifts Ungiven, see {@link #pickPile}. */
    public static boolean ownsPile(final Player ai, final SpellAbility sa) {
        final List<Card> pile = sa != null && isPile(sa) ? missing(ai, ai.getCardsIn(ZoneType.Library)) : List.of();
        return !pile.isEmpty() && pile.size() <= 2;
    }

    /** The next of the two cards for Gifts Ungiven, or null for no more. */
    public static Card pickPile(final Player ai, final CardCollectionView pool) {
        final List<Card> pile = missing(ai, ai.getCardsIn(ZoneType.Library));
        if (pile.size() == 1) { // the second one is a big creature, to be brought back later
            final Card big = ComputerUtilCard.getBestCreatureAI(CardLists.filter(ai.getCardsIn(ZoneType.Library),
                    c -> c.isCreature() && !isReturner(c)));
            if (big != null) {
                pile.add(big);
            }
        }
        for (final Card c : pile) {
            final Card found = byId(pool, c);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** What a search for the graveyard takes: the returners that are missing, and the outlet if all fits. Null for no opinion. */
    public static Card bury(final Player ai, final CardCollectionView pool, final SpellAbility search) {
        final Card drawer = returners(ai, List.of(ZoneType.Graveyard)).isEmpty() ? LifeDrawPlan.toBury(ai, pool) : null;
        if (drawer != null) {
            return drawer; // no loop has begun yet
        }
        // two returners, one of them to be cast: it brings back the outlet
        final List<Card> all = returners(ai, List.of(ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Hand));
        if (all.size() > 1 && !hasOutlet(ai, all.get(0))
                && ai.getCardsIn(ZoneType.Hand).stream().anyMatch(c -> isReturner(c) || isStarter(c))) {
            for (final Card c : pool) {
                if (isOutlet(ai, c, all.get(0))) {
                    return c;
                }
            }
        }
        final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
        if (returners(ai, List.of(ZoneType.Graveyard)).isEmpty() && library.stream().noneMatch(c -> isReturner(c) && !pool.contains(c))) {
            final List<Card> first = missing(ai, pool);
            if (!first.isEmpty() && isReturner(first.get(0)) && hasOutlet(ai, first.get(0))) {
                return first.get(0);
            }
        }
        final List<Card> have = returners(ai, List.of(ZoneType.Graveyard, ZoneType.Hand));
        boolean outlet = false;
        for (final Card c : ai.getCardsIn(ZoneType.Library)) {
            if (c.isCreature() && !pool.contains(c)) { // a card of this search that was chosen before
                if (isReturner(c)) {
                    have.add(c);
                } else {
                    outlet = true;
                }
            }
        }
        final int missing = Math.max(0, 2 - have.size());
        final boolean room = AbilityUtils.calculateAmount(search.getHostCard(), search.getParamOrDefault("ChangeNum", "1"), search) > 2;
        for (final Card c : pool) {
            if (!isReturner(c)) {
                continue;
            }
            if (!outlet && !hasOutlet(ai, c)) {
                for (final Card other : pool) {
                    if (room && isOutlet(ai, other, c)) {
                        return other;
                    }
                }
            } else if (missing > 0 && have.stream().noneMatch(h -> h.getName().equals(c.getName()))) {
                return c;
            }
        }
        return null;
    }

    private static List<Card> returners(final Player ai, final List<ZoneType> zones) {
        final List<Card> result = new ArrayList<>();
        for (final Card c : ai.getCardsIn(zones)) {
            if (isReturner(c) && result.stream().noneMatch(r -> r.getName().equals(c.getName()))) {
                result.add(c);
            }
        }
        return result;
    }

    private static boolean isOutlet(final Player ai, final Card card, final Card creature) {
        for (final SpellAbility sa : card.getSpellAbilities()) {
            if ((sa.getApi() == ApiType.Mill || sa.getApi() == ApiType.Token) && RecursionLoopPlan.sacrificesForFree(ai, sa, creature)) {
                return true;
            }
        }
        return false;
    }

    /** Whether there is an outlet in play, in the hand, or in the graveyard as a creature that a returner brings back. */
    private static boolean hasOutlet(final Player ai, final Card creature) {
        return outlet(ai, creature) != null || ai.getCardsIn(ZoneType.Hand).stream().anyMatch(c -> isOutlet(ai, c, creature))
                || ai.getCardsIn(ZoneType.Graveyard).stream().anyMatch(c -> c.isCreature() && isOutlet(ai, c, creature));
    }

    // ------------------------------------------------------------------------------------------------ what is missing

    /** The outlet in the graveyard (Warren Soultrader), if two returners are there and no other outlet is. */
    private static Card deadOutlet(final Player ai) {
        final List<Card> returners = returners(ai, List.of(ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Hand));
        if (returners.size() < 2 || outlet(ai, returners.get(0)) != null
                || ai.getCardsIn(ZoneType.Hand).stream().anyMatch(c -> isOutlet(ai, c, returners.get(0)))) {
            return null;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (isOutlet(ai, c, returners.get(0))) {
                return c;
            }
        }
        return null;
    }

    /** What an effect that chooses as it resolves (Incarnation Technique) brings back, or null for no opinion. */
    public static Card toReturn(final Player ai, final Iterable<Card> pool) {
        final Card start = start(ai);
        final Card wanted = start != null ? start : deadOutlet(ai);
        return wanted == null ? null : byId(pool, wanted);
    }

    /** Whether the card is a spell, no creature, that brings back one creature. */
    private static boolean isStarter(final Card c) {
        if (c.isCreature() || c.isLand()) {
            return false;
        }
        for (final SpellAbility spell : c.getSpellAbilities()) {
            for (SpellAbility sa = spell; sa != null && spell.isSpell(); sa = sa.getSubAbility()) {
                if (bringsBack(sa)) {
                    return true;
                }
            }
        }
        return c.getTriggers().stream().anyMatch(t -> "Card.Self".equals(t.getParam("ValidCard"))
                && "Battlefield".equals(t.getParam("Destination")) && bringsBack(t.ensureAbility())); // Animate Dead, Necromancy
    }

    private static boolean bringsBack(final SpellAbility sa) {
        return sa != null && sa.getApi() == ApiType.ChangeZone && "Graveyard".equals(sa.getParam("Origin"))
                && "Battlefield".equals(sa.getParam("Destination")) && !"2".equals(sa.getParam("TargetMin")); // Victimize
    }

    /** The cheapest reanimation spell of the pool, if that is all the loop misses. */
    static Card starter(final Player ai, final Iterable<Card> pool) {
        if (needsDrain(ai) && ai.getCardsIn(ZoneType.Hand).stream().noneMatch(ReturnerLoopPlan::isDrain)) {
            for (final Card c : pool) {
                if (isDrain(c)) {
                    return c;
                }
            }
        }
        final List<Card> returners = returners(ai, List.of(ZoneType.Graveyard));
        if (returners.size() < 2 || !hasOutlet(ai, returners.get(0)) || ai.getCardsIn(ZoneType.Hand).stream()
                .anyMatch(c -> isReturner(c) || isStarter(c))) {
            return null;
        }
        Card best = null;
        for (final Card c : pool) {
            if (isStarter(c) && (best == null || c.getCMC() < best.getCMC())) {
                best = c;
            }
        }
        return best;
    }
}
