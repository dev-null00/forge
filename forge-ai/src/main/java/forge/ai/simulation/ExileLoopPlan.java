package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.card.mana.ManaCost;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;

/**
 * Abdel Adrian, Gorion's Ward with two "exile until this leaves the battlefield" permanents (Oblivion Ring, Fiend Hunter,
 * All-Fates Stalker, Journey to Nowhere ...), called rings here.
 * <p>
 * The <i>hitter</i> exiles Abdel, and the <i>partner</i> exiles the hitter. Abdel comes back, exiles the partner and
 * whatever else is worth it, which returns the hitter, which exiles Abdel, which returns the partner, and so on: a
 * Soldier a round for each permanent that Abdel exiles. It ends when Abdel leaves the partner in play.
 * <p>
 * Everything after the last spell is a trigger, so the plan casts the pieces ({@link #next}) and then answers for the
 * triggers: {@link #aim}, {@link #owns} and {@link #pick}. What has been started is noted for the game itself: a copy
 * of it that is played out ahead has no such note, and never goes round.
 */
public final class ExileLoopPlan {
    static final String ABDEL = "Abdel Adrian, Gorion's Ward";
    private static final String SAGE = "Candlekeep Sage";
    private static final String STATUE = "Prized Statue";
    private static final int MAX_ROUNDS = 150;
    private static final int LIBRARY_LEFT = 12;
    private static final int FEW_CARDS = 45;
    private static final int MANA_FOR_CARDS = 3;

    private static final class Loop {
        private final int turn, player, hitter, partner;
        private int rounds;
        private boolean stopped;

        private Loop(final Player ai, final Card hitter, final Card partner) {
            this.turn = ai.getGame().getPhaseHandler().getTurn();
            this.player = ai.getId();
            this.hitter = hitter.getId();
            this.partner = partner.getId();
        }
    }

    private static final Map<Game, Loop> LOOPS = Collections.synchronizedMap(new WeakHashMap<>());

    /** The rings that were searched for: they are for the loop. */
    private static final Map<Game, Set<Integer>> FETCHED = Collections.synchronizedMap(new WeakHashMap<>());

    private ExileLoopPlan() {
    }

    private static Loop loop(final Player ai) {
        final Loop loop = LOOPS.get(ai.getGame());
        return loop != null && !loop.stopped && loop.player == ai.getId()
                && loop.turn == ai.getGame().getPhaseHandler().getTurn() ? loop : null;
    }

    // ------------------------------------------------------------------------------------------------ the cards

    /** What a ring exiles as it enters, or null if the card is no ring. */
    private static SpellAbility exile(final Card c) {
        SpellAbility exile = null;
        boolean returns = false;
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() != TriggerType.ChangesZone || !"Card.Self".equals(t.getParam("ValidCard"))) {
                continue;
            }
            final SpellAbility sa = t.ensureAbility();
            if (sa == null || sa.getApi() != ApiType.ChangeZone) {
                continue;
            }
            if ("Battlefield".equals(t.getParam("Destination")) && sa.usesTargeting()
                    && "Battlefield".equals(sa.getParam("Origin")) && "Exile".equals(sa.getParam("Destination"))) {
                exile = sa;
                returns |= "UntilHostLeavesPlay".equals(sa.getParam("Duration"));
            } else if (chooses(sa) && !c.getName().equals(ABDEL)) {
                exile = sa;
                returns = true;
            } else if ("Battlefield".equals(t.getParam("Origin")) && "ExiledWith".equals(sa.getParam("Defined"))) {
                returns = true;
            }
        }
        return returns ? exile : null;
    }

    /** Whether the own permanents to exile are chosen without targeting them (Glorious Protector). */
    private static boolean chooses(final SpellAbility sa) {
        return !sa.usesTargeting() && "Battlefield".equals(sa.getParam("Origin")) && "Exile".equals(sa.getParam("Destination"))
                && "UntilHostLeavesPlay".equals(sa.getParam("Duration")) && sa.getParamOrDefault("ChangeType", "").contains("YouCtrl");
    }

    /** Whether the card is a ring and the player's Abdel is in play to loop with it. */
    static boolean isRingFor(final Player player, final Card c) {
        return !c.isToken() && exile(c) != null && abdel(player, ZoneType.Battlefield) != null;
    }

    /** Whether the card is half of a loop with Abdel as the player's commander. */
    static boolean isPieceFor(final Player player, final Card c) {
        for (final Card abdel : player.getCommanders()) {
            if (abdel.getName().equals(ABDEL)) {
                return exile(c) != null && hits(player, c, abdel) || blinks(player, c, abdel);
            }
        }
        return false;
    }

    /** Whether the ring can exile the card once both are in play. */
    private static boolean hits(final Player ai, final Card ring, final Card target) {
        final SpellAbility exile = ring == target ? null : exile(ring);
        return exile != null && target.isValid(chooses(exile) ? exile.getParam("ChangeType").split(",")
                : exile.getTargetRestrictions().getValidTgts(), ai, ring, exile);
    }

    private static boolean pair(final Player ai, final Card abdel, final Card hitter, final Card partner) {
        return hits(ai, hitter, abdel) && hits(ai, partner, hitter);
    }

    private static List<Card> rings(final Iterable<Card> cards) {
        final List<Card> rings = new ArrayList<>();
        for (final Card c : cards) {
            if (!c.isToken() && exile(c) != null) {
                rings.add(c);
            }
        }
        return rings;
    }

    private static Card abdel(final Player ai, final ZoneType... zones) {
        for (final ZoneType zone : zones) {
            for (final Card c : ai.getCardsIn(zone)) {
                if (c.getName().equals(ABDEL)) {
                    return c;
                }
            }
        }
        return null;
    }

    private static Card byId(final Iterable<Card> cards, final int id) {
        for (final Card c : cards) {
            if (c.getId() == id) {
                return c;
            }
        }
        return null;
    }

    private static int cost(final SpellAbility sa) {
        return sa.getPayCosts() == null || sa.getPayCosts().getTotalMana() == null ? 0 : sa.getPayCosts().getTotalMana().getCMC();
    }

    /** The cheapest way to cast the card now (warp before the full price), or null. */
    private static SpellAbility cast(final Player ai, final List<SpellAbility> candidates, final Card card) {
        SpellAbility best = null;
        for (final SpellAbility sa : candidates) {
            if (sa != null && sa.isSpell() && card.equals(sa.getHostCard()) && (best == null || cost(sa) < cost(best))) {
                sa.setActivatingPlayer(ai);
                best = sa;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------ the spells

    /** The next piece to cast, if all that is missing can be paid for in this turn, or null. */
    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final Loop running = loop(ai);
        if (running != null) {
            // Abdel is under the hitter, or holds the partner: the other ring follows
            final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
            Card missing = null;
            final Card hitter = byId(ai.getCardsIn(ZoneType.Battlefield), running.hitter);
            if (hitter != null) {
                missing = byId(hand, running.partner);
            } else if (abdel(ai, ZoneType.Battlefield) != null) {
                missing = byId(hand, running.hitter);
            }
            final SpellAbility sa = missing == null ? null : cast(ai, candidates, missing);
            if (sa != null && approve.test(sa)) {
                return sa;
            }
        }
        final SpellAbility resumed = resume(ai, candidates, approve);
        if (resumed != null) {
            return resumed;
        }
        final Card abdel = abdel(ai, ZoneType.Battlefield, ZoneType.Hand, ZoneType.Command);
        if (abdel == null || !worthIt(ai)) {
            return null;
        }
        final boolean inPlay = abdel.isInZone(ZoneType.Battlefield);
        final SpellAbility castAbdel = inPlay ? null : cast(ai, candidates, abdel);
        if (!inPlay && castAbdel == null) {
            return null;
        }
        final int tax = abdel.isInZone(ZoneType.Command) ? 2 * ai.getCommanderCast(abdel) : 0;
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai) - (inPlay ? 0 : cost(castAbdel) + tax);
        final List<Card> inHand = rings(ai.getCardsIn(ZoneType.Hand));
        // Abdel holds the partner already, or will take it from the battlefield as he enters
        final List<Card> ready = rings(inPlay ? abdel.getExiledCards() : ai.getCardsIn(ZoneType.Battlefield));
        for (final Card hitter : inHand) {
            final SpellAbility castHitter = cast(ai, candidates, hitter);
            if (castHitter == null) {
                continue;
            }
            for (final Card partner : ready) {
                if (pair(ai, abdel, hitter, partner) && mana >= cost(castHitter) && payable(ai, tax, castAbdel, castHitter)) {
                    return start(ai, hitter, partner, inPlay ? castHitter : castAbdel, approve);
                }
            }
            for (final Card partner : inHand) {
                final SpellAbility castPartner = partner == hitter ? null : cast(ai, candidates, partner);
                if (castPartner != null && pair(ai, abdel, hitter, partner) && mana >= cost(castHitter) + cost(castPartner)
                        && payable(ai, tax, castAbdel, castHitter, castPartner)) {
                    return start(ai, hitter, partner, inPlay ? castHitter : castAbdel, approve);
                }
            }
        }
        final SpellAbility blink = blinkLoop(ai, candidates, approve, abdel, castAbdel, tax);
        if (blink != null) {
            return blink;
        }
        final SpellAbility tutor = inPlay ? tutor(ai, candidates, abdel, mana) : null;
        if (tutor != null && approve.test(tutor)) {
            return tutor;
        }
        // Abdel now, with the ring in play under him (see partnerToTake), and the hitter next turn
        if (!inPlay && mana >= 0) {
            for (final Card hitter : inHand) {
                for (final Card partner : ready) {
                    if (pair(ai, abdel, hitter, partner) && approve.test(castAbdel)) {
                        return castAbdel;
                    }
                }
            }
        }
        return inPlay && PlayPoints.of(ai) != null ? blinkForCards(ai, candidates, approve, abdel) : null;
    }

    /** With Candlekeep Sage every blink of Abdel draws two cards: with mana to spare for them, or else after the attack. */
    private static SpellAbility blinkForCards(final Player ai, final List<SpellAbility> candidates,
                                              final Predicate<SpellAbility> approve, final Card abdel) {
        if (!ai.isCardInPlay(SAGE)) {
            return null;
        }
        final int spare = ai.getGame().getPhaseHandler().is(PhaseType.MAIN2) ? 0 : MANA_FOR_CARDS;
        final boolean keepLast = blinkerIsReady(ai, abdel);
        for (final SpellAbility sa : candidates) {
            if (sa == null || !sa.isSpell() || !isBlink(sa) || keepLast && isLastBlink(ai, sa.getHostCard())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (ComputerUtilMana.getAvailableManaEstimate(ai) >= cost(sa) + spare && aimAtAbdel(ai, sa, abdel) && approve.test(sa)) {
                VetoLog.note(ai, "blink-for-cards | " + sa.getHostCard().getName());
                return sa;
            }
        }
        return null;
    }

    /**
     * The loop with a creature that blinks another one as it enters (Felidar Guardian, Restoration Angel), once it is under
     * Abdel: any blink of him brings both back, he exiles it, and its trigger, which waits on the stack, blinks him again.
     */
    private static SpellAbility blinkLoop(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve,
                                          final Card abdel, final SpellAbility castAbdel, final int tax) {
        final boolean inPlay = castAbdel == null;
        final List<SpellAbility> starters = new ArrayList<>();
        for (final SpellAbility sa : candidates) {
            if (sa != null && isBlink(sa) && !sa.isTrigger() && abdel.isValid(sa.getTargetRestrictions().getValidTgts(), ai, sa.getHostCard(), sa)) {
                sa.setActivatingPlayer(ai);
                starters.add(sa);
            }
        }
        starters.sort((a, b) -> cost(a) - cost(b));
        final boolean herder = ai.isCardInPlay("Soulherder"); // blinks him at the end of the turn, for nothing
        for (final Card c : inPlay ? abdel.getExiledCards() : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!blinks(ai, c, abdel)) {
                continue;
            }
            for (final SpellAbility starter : starters) {
                if (payable(ai, tax, castAbdel, starter) && (!inPlay || aimAtAbdel(ai, starter, abdel))) {
                    return start(ai, c, c, inPlay ? starter : castAbdel, approve);
                }
            }
            if (!inPlay && herder && payable(ai, tax, castAbdel)) {
                return start(ai, c, c, castAbdel, approve);
            }
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility castBlinker = blinks(ai, c, abdel) ? cast(ai, candidates, c) : null;
            if (castBlinker == null) {
                continue;
            }
            for (final SpellAbility starter : starters) {
                if (payable(ai, tax, castAbdel, castBlinker, starter)) {
                    return start(ai, c, c, inPlay ? castBlinker : castAbdel, approve);
                }
            }
            if (herder && payable(ai, tax, castAbdel, castBlinker)) {
                return start(ai, c, c, inPlay ? castBlinker : castAbdel, approve);
            }
        }
        return null;
    }

    /** Whether it exiles something and returns it at once. */
    private static boolean isBlink(final SpellAbility sa) {
        final SpellAbility back = sa.getSubAbility();
        return sa.getApi() == ApiType.ChangeZone && sa.usesTargeting()
                && "Battlefield".equals(sa.getParam("Origin")) && "Exile".equals(sa.getParam("Destination"))
                && back != null && back.getApi() == ApiType.ChangeZone && "Battlefield".equals(back.getParam("Destination"))
                && "Remembered".equals(back.getParam("Defined"));
    }

    /** Whether the card blinks Abdel as it enters. */
    private static boolean blinks(final Player ai, final Card c, final Card abdel) {
        for (final Trigger t : c.isToken() ? List.<Trigger>of() : c.getTriggers()) {
            final SpellAbility sa = t.getMode() == TriggerType.ChangesZone && "Card.Self".equals(t.getParam("ValidCard"))
                    && "Battlefield".equals(t.getParam("Destination")) ? t.ensureAbility() : null;
            if (sa != null && isBlink(sa)) {
                return abdel.isValid(sa.getTargetRestrictions().getValidTgts(), ai, c, sa);
            }
        }
        return false;
    }

    /** Whether a creature that makes the loop with a blink is in play, in the hand or under Abdel. */
    private static boolean blinkerIsReady(final Player ai, final Card abdel) {
        for (final CardCollectionView cards : List.of(ai.getCardsIn(ZoneType.Battlefield), ai.getCardsIn(ZoneType.Hand),
                new CardCollection(abdel.getExiledCards()))) {
            for (final Card c : cards) {
                if (blinks(ai, c, abdel)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isLastBlink(final Player ai, final Card blink) {
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            for (final SpellAbility sa : c == blink ? List.<SpellAbility>of() : c.getSpellAbilities()) {
                if (sa.isSpell() && isBlink(sa)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Aims the blink at Abdel, and at a land if it needs a second target (Ghostly Flicker). */
    private static boolean aimAtAbdel(final Player ai, final SpellAbility sa, final Card abdel) {
        sa.resetTargets();
        if (!sa.canTarget(abdel) || !sa.getTargets().add(abdel)) {
            return false;
        }
        for (final Card c : ai.getLandsInPlay()) {
            if (sa.getTargets().size() < sa.getMinTargets() && sa.canTarget(c)) {
                sa.getTargets().add(c);
            }
        }
        return sa.getTargets().size() >= sa.getMinTargets();
    }

    /** Whether the colours are there to cast all of these this turn, the first of which may be null. */
    private static boolean payable(final Player ai, final int tax, final SpellAbility... spells) {
        final ManaCostBeingPaid all = new ManaCostBeingPaid(ManaCost.ZERO);
        SpellAbility last = null;
        for (final SpellAbility sa : spells) {
            if (sa != null) {
                all.addManaCost(sa.getPayCosts().getTotalMana());
                last = sa;
            }
        }
        if (spells[0] != null) {
            all.increaseGenericMana(tax);
        }
        return ComputerUtilMana.canPayManaCost(all, last, ai, false);
    }

    /** The ring in play under which the AI's own Abdel is, from a loop that was not completed, or null. */
    private static Card holderOfAbdel(final Player ai) {
        for (final Card ring : rings(ai.getCardsIn(ZoneType.Battlefield))) {
            for (final Card c : ring.getExiledCards()) {
                if (c.getName().equals(ABDEL) && ai.equals(c.getOwner())) {
                    return ring;
                }
            }
        }
        return null;
    }

    /** Goes on with a loop of an earlier turn: Abdel is still under the hitter, and the partner can be cast now. */
    private static SpellAbility resume(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final Card hitter = holderOfAbdel(ai);
        if (hitter == null || !worthIt(ai)) {
            return null;
        }
        for (final Card partner : rings(ai.getCardsIn(ZoneType.Hand))) {
            final SpellAbility sa = hits(ai, partner, hitter) ? cast(ai, candidates, partner) : null;
            if (sa != null && approve.test(sa)) {
                return start(ai, hitter, partner, sa, approve);
            }
        }
        return null;
    }

    /** A search that finds the ring which completes a pair with one that is ready. */
    private static SpellAbility tutor(final Player ai, final List<SpellAbility> candidates, final Card abdel, final int mana) {
        final List<Card> ready = ready(ai, abdel);
        for (final SpellAbility sa : candidates) {
            if (!TutorPlan.isLibraryTutor(sa) || cost(sa) > mana) {
                continue;
            }
            final CardCollection found = picks(ai, TutorPlan.pool(ai, sa), 1);
            if (found != null && ready.stream().anyMatch(r -> loops(ai, abdel, found.get(0), r))) {
                return sa;
            }
        }
        return null;
    }

    private static SpellAbility start(final Player ai, final Card hitter, final Card partner, final SpellAbility first,
                                      final Predicate<SpellAbility> approve) {
        if (!approve.test(first)) {
            return null;
        }
        LOOPS.put(ai.getGame(), new Loop(ai, hitter, partner));
        VetoLog.note(ai, "exile-loop | " + hitter.getName() + " for Abdel, " + partner.getName() + " for it");
        return first;
    }

    /** Not when Abdel's draws would kill the AI. */
    private static boolean worthIt(final Player ai) {
        if (ai.getCardsIn(ZoneType.Library).size() <= 2 * LIBRARY_LEFT) {
            return false;
        }
        for (final Player opp : ai.getOpponents()) {
            if (opp.isCardInPlay("Orcish Bowmasters") && ai.isCardInPlay(SAGE)) {
                return false;
            }
        }
        return true;
    }

    /** The rings that can be part of the loop as they are: under Abdel or in the hand, or in play before he comes. */
    private static List<Card> ready(final Player ai, final Card abdel) {
        final List<Card> ready = rings(ai.getCardsIn(ZoneType.Hand));
        ready.addAll(rings(abdel.isInZone(ZoneType.Battlefield) ? abdel.getExiledCards() : ai.getCardsIn(ZoneType.Battlefield)));
        return ready;
    }

    /** Whether the two make the loop. Only a ring in the hand can be the hitter: it has to enter with Abdel in play. */
    private static boolean loops(final Player ai, final Card abdel, final Card a, final Card b) {
        return !a.isInZone(ZoneType.Battlefield) && !a.isInZone(ZoneType.Exile) && pair(ai, abdel, a, b)
                || !b.isInZone(ZoneType.Battlefield) && !b.isInZone(ZoneType.Exile) && pair(ai, abdel, b, a);
    }

    /** What to search the library for: the ring that completes a pair, else a first one. Null if there is nothing to add. */
    static CardCollection picks(final Player ai, final Iterable<Card> pool, final int n) {
        final Card abdel = n == 1 ? abdel(ai, ZoneType.Battlefield, ZoneType.Hand, ZoneType.Command) : null;
        if (abdel == null) {
            return null;
        }
        final List<Card> ready = ready(ai, abdel);
        for (final Card a : ready) {
            for (final Card b : ready) {
                if (a != b && loops(ai, abdel, a, b)) {
                    return null;
                }
            }
        }
        Card best = null;
        int bestScore = 0;
        for (final Card c : rings(pool)) {
            int score = hits(ai, c, abdel) ? 20 - c.getCMC() : 0;
            for (final Card other : ready) {
                score = loops(ai, abdel, c, other) ? Math.max(score, 100 - c.getCMC()) : score;
            }
            if (score > bestScore) {
                best = c;
                bestScore = score;
            }
        }
        return best == null ? null : new CardCollection(best);
    }

    /** Whether a card in the hand can fetch a second ring for this one. */
    private static boolean canFetchPartner(final Player ai, final Card abdel, final Card ring) {
        for (final Card tutor : ai.getCardsIn(ZoneType.Hand)) {
            final List<SpellAbility> searches = new ArrayList<>(tutor.getSpellAbilities());
            for (final Trigger t : tutor.getTriggers()) {
                searches.add(t.ensureAbility());
            }
            for (final SpellAbility sa : searches) {
                if (sa == null || sa.getApi() != ApiType.ChangeZone || !"Library".equals(sa.getParam("Origin"))
                        || !"Hand".equals(sa.getParam("Destination"))) {
                    continue;
                }
                for (final Card c : rings(TutorPlan.pool(ai, sa))) {
                    if (loops(ai, abdel, ring, c)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether an opponent's creatures come close to killing the AI, so that a ring is needed for one of them. */
    static boolean inDanger(final Player ai) {
        for (final Player opp : ai.getOpponents()) {
            int power = 0;
            for (final Card c : opp.getCreaturesInPlay()) {
                power += Math.max(0, c.getNetPower());
            }
            if (power * 3 >= ai.getLife() * 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * Two rings that make the loop are not spent on other things. One that can take Abdel waits for the other, unless the AI
     * is about to die or an opponent shows a combo.
     */
    static boolean held(final Player ai, final SpellAbility sa) {
        final Card host = sa == null ? null : sa.getHostCard();
        if (host == null || !sa.isSpell() || !host.isInZone(ZoneType.Hand) || !ai.equals(host.getController())) {
            return false;
        }
        final Card abdel = abdel(ai, ZoneType.Battlefield, ZoneType.Hand, ZoneType.Command);
        if (abdel != null && isBlink(sa) && !inDanger(ai)) {
            return isLastBlink(ai, host) && blinkerIsReady(ai, abdel);
        }
        if (exile(host) == null) {
            return false;
        }
        if (abdel == null) {
            final Card hitter = holderOfAbdel(ai);
            return hitter != null && hits(ai, host, hitter);
        }
        for (final Card other : rings(ai.getCardsIn(ZoneType.Hand))) {
            if (pair(ai, abdel, host, other) || pair(ai, abdel, other, host)) {
                return true;
            }
        }
        for (final Card partner : rings(abdel.isInZone(ZoneType.Battlefield) ? abdel.getExiledCards() : ai.getCardsIn(ZoneType.Battlefield))) {
            if (pair(ai, abdel, host, partner)) {
                return true;
            }
        }
        final Set<Integer> fetched = FETCHED.get(ai.getGame());
        return !inDanger(ai) && (fetched != null && fetched.contains(host.getId()) || canFetchPartner(ai, abdel, host)
                || hits(ai, host, abdel) && ComboCatalog.visibleThreat(ai) == 0); // a mana creature is not worth half of the combo
    }

    /**
     * The ring in play that Abdel takes with him as he enters, when the hand holds the one that starts the loop with it;
     * otherwise the ring stays where it is, and he is of no use to it.
     */
    public static Card partnerToTake(final Player ai, final SpellAbility sa, final Iterable<Card> cards) {
        final Card abdel = sa == null ? null : sa.getHostCard();
        if (abdel == null || !abdel.getName().equals(ABDEL) || sa.getApi() != ApiType.ChangeZone) {
            return null;
        }
        for (final Card hitter : rings(ai.getCardsIn(ZoneType.Hand))) {
            for (final Card partner : rings(cards)) {
                if (partner.isInZone(ZoneType.Battlefield) && pair(ai, abdel, hitter, partner)) {
                    return partner;
                }
            }
        }
        for (final Card c : cards) {
            if (c.isInZone(ZoneType.Battlefield) && ai.equals(c.getController()) && blinks(ai, c, abdel)) {
                return c; // then any blink starts the loop
            }
        }
        return null;
    }

    /**
     * Without the loop, Abdel leaves alone what makes mana: a Soldier is not worth a Signet. With half of the library gone he
     * also leaves what draws a card each time it comes back (Lembas), as Restoration Angel can go round with him.
     */
    public static CardCollection withoutMana(final Player ai, final SpellAbility sa, final CardCollection cards) {
        final CardCollection rest = new CardCollection(cards);
        if (sa != null && sa.getHostCard() != null && sa.getHostCard().getName().equals(ABDEL) && sa.getApi() == ApiType.ChangeZone) {
            final boolean fewCards = ai.getCardsIn(ZoneType.Library).size() <= FEW_CARDS;
            rest.removeIf(c -> !c.getManaAbilities().isEmpty() || fewCards && drawsAsItEnters(c));
        }
        return rest;
    }

    private static boolean drawsAsItEnters(final Card c) {
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                for (SpellAbility sa = t.ensureAbility(); sa != null; sa = sa.getSubAbility()) {
                    if (sa.getApi() == ApiType.Draw) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------ the triggers

    /** Aims a ring's trigger if it belongs to the loop. @return whether it did */
    public static boolean aim(final Player ai, final SpellAbility trigger) {
        final Loop loop = trigger == null ? null : loop(ai);
        final SpellAbility sa = trigger instanceof WrappedAbility w ? w.getWrappedAbility() : trigger;
        if (loop == null || sa.getHostCard() == null || sa.getApi() != ApiType.ChangeZone || !sa.usesTargeting()) {
            return false;
        }
        final Card target = next(ai, loop, sa);
        if (target == null) {
            return false;
        }
        sa.resetTargets();
        return sa.canTarget(target) && sa.getTargets().add(target);
    }

    /** What the ring has to exile for the loop to go on, or null if this is not one of its two rings. */
    private static Card next(final Player ai, final Loop loop, final SpellAbility sa) {
        final int host = sa.getHostCard().getId();
        return host == loop.hitter ? abdel(ai, ZoneType.Battlefield)
                : host == loop.partner ? byId(ai.getCardsIn(ZoneType.Battlefield), loop.hitter) : null;
    }

    /** Whether it is the trigger of a ring of the loop that chooses, for which {@link #pickFor} has the answer. */
    public static boolean ownsChoice(final Player ai, final SpellAbility sa) {
        final Loop loop = sa == null || sa.getHostCard() == null || sa.getApi() != ApiType.ChangeZone || !chooses(sa) ? null : loop(ai);
        return loop != null && (sa.getHostCard().getId() == loop.hitter || sa.getHostCard().getId() == loop.partner);
    }

    /** What Glorious Protector exiles in a loop, and null for no more. */
    public static Card pickFor(final Player ai, final SpellAbility sa, final CardCollection cards) {
        final Card target = next(ai, loop(ai), sa);
        return cards.contains(target) ? target : null;
    }

    /** Whether it is Abdel's trigger in a loop, for which {@link #pick} has the answer. */
    public static boolean owns(final Player ai, final SpellAbility sa) {
        final Loop loop = LOOPS.get(ai.getGame());
        return loop != null && loop.player == ai.getId() && loop.turn == ai.getGame().getPhaseHandler().getTurn()
                && sa != null && sa.getHostCard() != null && sa.getHostCard().getName().equals(ABDEL)
                && sa.getApi() == ApiType.ChangeZone;
    }

    /** The next card for Abdel to exile, or null for no more. */
    public static Card pick(final Player ai, final Iterable<Card> cards) {
        final Loop loop = loop(ai);
        if (loop == null) {
            return null;
        }
        final Card partner = byId(cards, loop.partner);
        if (partner != null) {
            if (loop.rounds >= MAX_ROUNDS || enough(ai)) {
                loop.stopped = true;
                VetoLog.note(ai, "exile-loop | done after " + loop.rounds + " rounds");
                return null;
            }
            loop.rounds++;
            ai.getGame().getStack().clearTriggerRepeats(); // going on is a choice, so the loop is no draw (CR 104.4b)
            return partner;
        }
        for (final Card c : cards) {
            if (!c.isToken() && (c.getName().equals(SAGE) || c.getName().equals(STATUE)
                    || c.isArtifact() && !c.isCreature() && !c.getManaAbilities().isEmpty() && !c.getName().equals("Chrome Mox"))) {
                return c;
            }
        }
        return null;
    }

    /** Enough Soldiers to kill everybody through their blockers, or no cards left to go on. */
    private static boolean enough(final Player ai) {
        int soldiers = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            soldiers += c.isToken() ? 1 : 0;
        }
        int needed = 10; // and some more, for the blockers and the life of the turns until the attack
        for (final Player opp : ai.getOpponents()) {
            needed += (Math.max(0, opp.getLife()) + opp.getCreaturesInPlay().size()) * 3 / 2;
        }
        return soldiers >= needed || ai.getCardsIn(ZoneType.Library).size() <= LIBRARY_LEFT;
    }

    /** Whether an optional trigger would only blink Abdel for Soldiers that are not needed (Restoration Angel under him). */
    public static boolean needless(final Player ai, final SpellAbility sa) {
        if (sa.getApi() != ApiType.ChangeZone || !sa.usesTargeting()) {
            return false;
        }
        for (final Card c : sa.getTargets().getTargetCards()) {
            if (c.getName().equals(ABDEL) && ai.equals(c.getController())) {
                return enough(ai);
            }
        }
        return false;
    }

    /** Notes a ring that was searched for, so that it is not spent on something else (see {@link #held}). */
    public static void noteFetched(final Player ai, final Card card) {
        if (card != null && exile(card) != null && abdel(ai, ZoneType.Battlefield, ZoneType.Hand, ZoneType.Command) != null) {
            FETCHED.computeIfAbsent(ai.getGame(), g -> new HashSet<>()).add(card.getId());
        }
    }

    /** What may be exiled for another card's sake: not a ring in the hand of Abdel's deck, nor a piece of a running loop. */
    public static CardCollection withoutPieces(final Player ai, final CardCollection cards) {
        final Loop loop = loop(ai);
        final boolean deck = abdel(ai, ZoneType.Battlefield, ZoneType.Hand, ZoneType.Command, ZoneType.Exile) != null;
        final CardCollection rest = new CardCollection(cards);
        rest.removeIf(c -> deck && c.isInZone(ZoneType.Hand) && ai.equals(c.getOwner()) && exile(c) != null
                || loop != null && ai.equals(c.getController())
                && (c.getId() == loop.hitter || c.getId() == loop.partner || c.getName().equals(ABDEL)));
        return rest;
    }

    /** Whether a commander that was exiled has to stay there, to be returned by the loop. */
    public static boolean staysExiled(final Player ai, final Card commander) {
        return commander != null && commander.isInZone(ZoneType.Exile) && loop(ai) != null
                && (commander.getName().equals(ABDEL) || commander.getName().equals(SAGE));
    }
}
