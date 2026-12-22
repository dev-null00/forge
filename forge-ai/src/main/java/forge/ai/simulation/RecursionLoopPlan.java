package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.RunawayLoop;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostSacrifice;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * A creature that comes back from the graveyard for mana (Reassembling Skeleton, Gravecrawler) and a permanent that sacrifices
 * it for free, when a round gives back the mana it costs: from the outlet (Phyrexian Altar, Warren Soultrader) and from what
 * triggers as it dies (Pitiless Plunderer, twice with Teysa Karlov). Every round drains the opponents, or draws cards for as
 * long as nothing in play drains. Recognised by what the cards do, not by their names.
 */
public final class RecursionLoopPlan {
    private static final int LIFE_LEFT = 5;
    private static final int LIBRARY_LEFT = 12;

    private RecursionLoopPlan() {
    }

    /** What a round brings. */
    static final class Round {
        /** {@code drain} counts what every opponent loses and what one target loses, {@code aimed} only the latter. */
        int mana, coloured, life, drain, aimed, cards;
    }

    /** The mana that brings the card back from the graveyard, or -1 if it does not come back by itself. */
    private static int costToReturn(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.ChangeZone && "Graveyard".equals(sa.getParam("ActivationZone"))
                    && "Battlefield".equals(sa.getParam("Destination")) && !sa.usesTargeting() && sa.getPayCosts().isOnlyManaCost()) {
                return sa.getPayCosts().getTotalMana().getCMC();
            }
        }
        for (final StaticAbility st : c.getStaticAbilities()) {
            if (isCastFromGraveyard(st)) {
                return c.getCMC();
            }
        }
        return -1;
    }

    private static boolean isCastFromGraveyard(final StaticAbility st) {
        return "Card.Self".equals(st.getParam("Affected")) && "Graveyard".equals(st.getParam("AffectedZone")) && st.hasParam("MayPlay");
    }

    static boolean comesBack(final Card c) {
        return c.isCreature() && costToReturn(c) >= 0;
    }

    /** Gravecrawler needs another Zombie once it is gone. */
    private static boolean conditionHolds(final Player ai, final Card returner) {
        for (final StaticAbility st : returner.getStaticAbilities()) {
            if (isCastFromGraveyard(st) && st.hasParam("IsPresent")
                    && ai.getCardsIn(ZoneType.Battlefield).stream().noneMatch(c -> c != returner
                            && c.isValid(st.getParam("IsPresent").split(","), ai, returner, null))) {
                return false;
            }
        }
        return true;
    }

    /** Whether the ability sacrifices the creature and costs nothing else but life. */
    static boolean isFreeOutlet(final Player ai, final SpellAbility sa, final Card creature) {
        final Card host = sa == null ? null : sa.getHostCard();
        return host != null && host != creature && host.isInZone(ZoneType.Battlefield) && ai.equals(host.getController())
                && sacrificesForFree(ai, sa, creature);
    }

    static boolean sacrificesForFree(final Player ai, final SpellAbility sa, final Card creature) {
        if (!sa.isActivatedAbility() || sa.getPayCosts() == null || sa.hasParam("ActivationLimit")) {
            return false;
        }
        boolean sacrifices = false;
        for (final CostPart part : sa.getPayCosts().getCostParts()) {
            if (part instanceof CostSacrifice && "1".equals(part.getAmount()) && !part.payCostFromSource()
                    && creature.isValid(part.getType().split(";"), ai, sa.getHostCard(), sa)) {
                sacrifices = true;
            } else if (!(part instanceof CostPayLife)) {
                return false;
            }
        }
        return sacrifices;
    }

    private static int amount(final SpellAbility sa, final String param) {
        try {
            return AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault(param, "1"), sa);
        } catch (final RuntimeException e) {
            return 0;
        }
    }

    /** Adds what an ability and those that follow it do. */
    private static void add(final Round round, final SpellAbility first, final int times) {
        for (SpellAbility sa = first; sa != null; sa = sa.getSubAbility()) {
            if (sa.isManaAbility()) {
                final int made = sa.amountOfManaGenerated(true);
                round.mana += times * made;
                round.coloured += "C".equals(sa.getParam("Produced")) ? 0 : times * made;
            } else if (sa.getApi() == ApiType.Token && sa.getParamOrDefault("TokenScript", "").contains("treasure")) {
                round.mana += times;
                round.coloured += times;
            } else if (sa.getApi() == ApiType.GainLife) {
                round.life += times * amount(sa, "LifeAmount");
            } else if (sa.getApi() == ApiType.LoseLife && !"You".equals(sa.getParam("Defined"))) {
                round.drain += times * amount(sa, "LifeAmount");
                round.aimed += sa.usesTargeting() ? times * amount(sa, "LifeAmount") : 0;
            } else if (sa.getApi() == ApiType.DealDamage) {
                if ("You".equals(sa.getParam("Defined"))) {
                    round.life -= times * amount(sa, "NumDmg");
                } else if (sa.getParamOrDefault("Defined", "").contains("Opponent")) {
                    round.drain += times * amount(sa, "NumDmg");
                }
            } else if (sa.getApi() == ApiType.Draw && !sa.usesTargeting()) {
                round.cards += times;
            }
        }
    }

    /** What happens when the creature is sacrificed to the outlet. */
    private static Round round(final Player ai, final SpellAbility outlet, final Card creature) {
        return round(ai, outlet, creature, null);
    }

    /** The same as if the card {@code toCome}, which may be null, were in play too. */
    static Round round(final Player ai, final SpellAbility outlet, final Card creature, final Card toCome) {
        final List<Card> board = new ArrayList<>(ai.getCardsIn(ZoneType.Battlefield));
        if (toCome != null) {
            board.add(toCome);
        }
        final Round round = new Round();
        for (final CostPart part : outlet.getPayCosts().getCostParts()) {
            round.life -= part instanceof CostPayLife ? part.getAbilityAmount(outlet) : 0;
        }
        add(round, outlet, 1);
        int times = 1; // Teysa Karlov: once more
        for (final Card c : board) {
            for (final StaticAbility st : c.getStaticAbilities()) {
                times += st.checkMode(StaticAbilityMode.Panharmonicon) && "Graveyard".equals(st.getParam("Destination")) ? 1 : 0;
            }
        }
        for (final Card c : board) {
            for (final Trigger t : c.getTriggers()) {
                if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Origin"))
                        && "Graveyard".equals(t.getParam("Destination"))
                        && creature.isValid(t.getParamOrDefault("ValidCard", "Card").split(","), ai, c, null)) {
                    add(round, t.ensureAbility(), times);
                }
            }
        }
        return round;
    }

    static boolean drains(final Player ai, final SpellAbility outlet, final Card creature) {
        return round(ai, outlet, creature).drain > 0;
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final List<Card> creatures = new ArrayList<>(ai.getCreaturesInPlay());
        creatures.addAll(ai.getCardsIn(ZoneType.Graveyard));
        for (final Card c : creatures) {
            if (!c.isToken() && comesBack(c) && conditionHolds(ai, c)) {
                final SpellAbility outlet = outlet(ai, candidates, c);
                final SpellAbility step = outlet == null ? null : c.isInPlay() ? outlet : comeBack(ai, candidates, c);
                if (step == null || RunawayLoop.exceeded(step, LoopRunner.MAX_ACTIVATIONS)) {
                    continue;
                }
                final SpellAbility drain = drains(ai, outlet, c) ? null : drainFromHand(ai, candidates, approve);
                if (drain != null) {
                    return drain;
                }
                if (c.isInPlay()) {
                    SacMarks.mark(c);
                    if (step.isManaAbility()) {
                        step.getManaPart().setExpressChoice(c.getColor()); // the mana has to bring it back
                    }
                    aimAtTheWeakest(ai, step);
                }
                if (approve.test(step)) {
                    VetoLog.note(ai, "recursion-loop | " + step.getHostCard().getName() + " with " + c.getName());
                    return step;
                }
            }
        }
        return null;
    }

    /** The outlet with which a round pays for itself and is worth something, the one that costs the least life. */
    private static SpellAbility outlet(final Player ai, final List<SpellAbility> candidates, final Card creature) {
        final int cost = costToReturn(creature);
        SpellAbility best = null;
        int bestLife = 0;
        for (final SpellAbility sa : candidates) {
            if (!isFreeOutlet(ai, sa, creature)) {
                continue;
            }
            final Round round = round(ai, sa, creature);
            final boolean pays = round.mana >= cost && round.coloured > 0;
            final boolean digs = round.cards > 0 && ai.getCardsIn(ZoneType.Library).size() > LIBRARY_LEFT
                    && CatalogPlan.lifePerDraw(ai) == 0;
            final int punished = round.cards * CatalogPlan.lifePerDraw(ai);
            if (punished > 0 && ai.getLife() - punished < CatalogPlan.SAFE_LIFE) {
                continue;
            }
            if (pays && (round.drain > 0 && !decks(ai, round) || digs) && (round.life >= 0 || ai.getLife() > LIFE_LEFT)
                    && (best == null || round.life > bestLife)) {
                best = sa;
                bestLife = round.life;
            }
        }
        if (best != null) {
            best.setActivatingPlayer(ai);
            best.resetTargets();
        }
        return best;
    }

    /** Whether the cards that every round draws run out before the opponents are dead (Liliana, Dreadhorde General). */
    private static boolean decks(final Player ai, final Round round) {
        int life = 0;
        for (final Player opp : ai.getOpponents()) {
            life += Math.max(0, opp.getLife());
        }
        final int each = round.drain - round.aimed;
        final int rounds = each > 0 ? life / Math.max(1, each * ai.getOpponents().size() + round.aimed) + 1 : life / round.aimed + 1;
        final int library = ai.getCardsIn(ZoneType.Library).size();
        return library - round.cards * rounds < 1 && library - round.cards < LIBRARY_LEFT;
    }

    /** What drains is cast before the loop goes on drawing for it. */
    private static SpellAbility drainFromHand(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        for (final SpellAbility sa : candidates) {
            if (sa != null && sa.isSpell() && ai.equals(sa.getHostCard().getController()) && ReturnerLoopPlan.isDrain(sa.getHostCard())) {
                sa.setActivatingPlayer(ai);
                if (approve.test(CatalogPlan.withoutX(sa))) {
                    VetoLog.note(ai, "recursion-loop | first " + sa.getHostCard().getName());
                    return sa;
                }
            }
        }
        return null;
    }

    private static SpellAbility comeBack(final Player ai, final List<SpellAbility> candidates, final Card creature) {
        for (final SpellAbility sa : candidates) {
            if (sa != null && creature.equals(sa.getHostCard()) && (sa.isSpell() || sa.getApi() == ApiType.ChangeZone)) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                return sa;
            }
        }
        return null;
    }

    /** Yawgmoth's counter goes to the opponents' smallest creature; without one there is no target. */
    static void aimAtTheWeakest(final Player ai, final SpellAbility outlet) {
        if (!outlet.usesTargeting()) {
            return;
        }
        Card weakest = null;
        for (final Player opp : ai.getOpponents()) {
            for (final Card c : opp.getCreaturesInPlay()) {
                if (outlet.canTarget(c) && (weakest == null || c.getNetToughness() < weakest.getNetToughness())) {
                    weakest = c;
                }
            }
        }
        if (weakest != null) {
            outlet.getTargets().add(weakest);
        }
    }
}
