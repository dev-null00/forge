package forge.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import forge.ai.simulation.CatalogPlan;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.keyword.Keyword;
import forge.game.player.Player;

/**
 * The attack of a crowd (a hundred tokens), for which the usual evaluation of every attacker and blocker takes too long. It
 * only counts: it kills every opponent it can, and sends what it can spare at the one it hurts most of those that are left. As many stay at home
 * as it takes to survive the attack of any opponent that is left.
 */
final class CrowdAttack {
    private static final int CROWD = 15;
    private static final int LIFE_LEFT = 5;

    private final Player ai;
    private final List<Card> free = new ArrayList<>();
    /** Creatures that block next turn: those at home, flying (or with reach) and others. */
    private int flyers;
    private int others;

    private CrowdAttack(final Player ai) {
        this.ai = ai;
        for (final Card c : ai.getCreaturesInPlay()) {
            count(c, 1);
        }
    }

    private void count(final Card c, final int change) {
        if (c.hasKeyword(Keyword.FLYING) || c.hasKeyword(Keyword.REACH)) {
            flyers += change;
        } else {
            others += change;
        }
    }

    /** @return whether it declared the attack; if not, the usual way decides */
    static boolean declare(final Player ai, final Combat combat) {
        final List<Player> alive = new ArrayList<>(ai.getOpponents());
        final List<Player> targets = new ArrayList<>(alive);
        targets.removeIf(p -> !p.canLoseLife() || p.cantLoseForZeroOrLessLife() || ComputerUtil.hasAFogEffect(p, ai, true)
                || ai.getCreaturesInPlay().stream().anyMatch(c -> CombatUtil.getAttackCost(ai.getGame(), c, p) != null));
        final CrowdAttack plan = new CrowdAttack(ai);
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.getNetPower() > 0 && !combat.isAttacking(c) && !CatalogPlan.staysHome(ai, c)
                    && targets.stream().allMatch(p -> CombatUtil.canAttack(c, p))) {
                plan.free.add(c);
            }
        }
        if (plan.free.size() < CROWD || targets.isEmpty()) {
            return false;
        }
        final boolean lost = !plan.survives(alive, List.of());
        final List<Player> dying = new ArrayList<>();
        targets.sort(Comparator.comparingInt((Player p) -> p.getLife() + p.getCreaturesInPlay().size()));
        for (final Player opp : new ArrayList<>(targets)) {
            final List<Card> killers = AiAttackController.enoughToKill(plan.free, opp);
            final List<Player> rest = new ArrayList<>(alive);
            rest.remove(opp);
            if (killers != null && (lost || plan.survives(rest, killers))) {
                plan.send(combat, killers, opp);
                alive.remove(opp);
                targets.remove(opp);
                dying.add(opp);
            }
        }
        if (!alive.isEmpty()) {
            plan.hurt(combat, alive, targets);
        } else if (!dying.isEmpty()) {
            plan.reinforce(combat, dying); // nobody is left to attack back
        }
        if (combat.getAttackers().isEmpty()) {
            return false;
        }
        if (CombatUtil.validateAttackers(combat)) {
            return true;
        }
        CardLists.filterControlledBy(combat.getAttackers(), ai).forEach(combat::removeFromCombat);
        return false;
    }

    private void send(final Combat combat, final List<Card> attackers, final Player opp) {
        for (final Card c : attackers) {
            combat.addAttacker(c, opp);
            if (!c.hasKeyword(Keyword.VIGILANCE)) {
                count(c, -1);
            }
        }
        free.removeAll(attackers);
    }

    /** All the others attack as well, spread over the opponents, in case one gains life or has another blocker. */
    private void reinforce(final Combat combat, final List<Player> dying) {
        final List<Card> spare = new ArrayList<>(free);
        spare.removeIf(AiAttackController::matters);
        final int share = (spare.size() + dying.size() - 1) / dying.size();
        for (int i = 0; i < dying.size(); i++) {
            send(combat, new ArrayList<>(spare.subList(Math.min(i * share, spare.size()), Math.min((i + 1) * share, spare.size()))), dying.get(i));
        }
    }

    /** Sends all that are not needed at home at the opponent who loses the largest part of its life. */
    private void hurt(final Combat combat, final List<Player> alive, final List<Player> targets) {
        final List<Card> spare = AiAttackController.leastImportantFirst(free);
        spare.removeIf(AiAttackController::matters); // they are for a kill
        int n = spare.size();
        while (n > 0 && !survives(alive, spare.subList(0, n))) {
            n--;
        }
        Player best = null;
        double most = 0;
        for (final Player opp : targets) {
            final int damage = spare.subList(0, n).stream().map(c -> AiAttackController.damageInCrowd(c, opp)).sorted(Comparator.reverseOrder())
                    .skip(opp.getCreaturesInPlay().size()).mapToInt(Integer::intValue).sum();
            if ((double) damage / opp.getLife() > most) {
                most = (double) damage / opp.getLife();
                best = opp;
            }
        }
        if (best != null) {
            send(combat, new ArrayList<>(spare.subList(0, n)), best);
        }
    }

    /** Whether the AI lives through the attack of each of these opponents when the given creatures have attacked. */
    private boolean survives(final List<Player> opponents, final List<Card> attackers) {
        int flying = flyers;
        int walking = others;
        for (final Card c : attackers) {
            if (c.hasKeyword(Keyword.VIGILANCE)) {
                continue;
            }
            if (c.hasKeyword(Keyword.FLYING) || c.hasKeyword(Keyword.REACH)) {
                flying--;
            } else {
                walking--;
            }
        }
        for (final Player opp : opponents) {
            final List<Card> hostile = new ArrayList<>(opp.getCreaturesInPlay());
            hostile.removeIf(c -> c.getNetPower() <= 0 || c.hasKeyword(Keyword.DEFENDER));
            CardLists.sortByPowerDesc(hostile);
            int damage = 0;
            int highBlockers = flying;
            for (final Card c : hostile) { // the strongest is blocked first
                if (c.hasKeyword(Keyword.FLYING) && highBlockers-- <= 0) {
                    damage += c.getNetPower();
                }
            }
            int blockers = walking + Math.max(0, highBlockers);
            for (final Card c : hostile) {
                if (!c.hasKeyword(Keyword.FLYING) && blockers-- <= 0) {
                    damage += c.getNetPower();
                }
            }
            if (damage > 0 && ai.getLife() - damage < LIFE_LEFT) {
                return false;
            }
        }
        return true;
    }
}
