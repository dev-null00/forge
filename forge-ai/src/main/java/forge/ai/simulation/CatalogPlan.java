package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.ability.effects.CharmEffect;
import forge.game.card.CardLists;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.card.CardCollection;
import forge.game.combat.CombatUtil;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostSacrifice;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;

/**
 * Plays the {@code build} combos of {@code ai-combos.txt}: it searches for the missing pieces, casts them as soon as they can
 * be paid, and aims the triggers named in the {@code aim} lines. A combo that only needs that is taught with lines in the file.
 */
public final class CatalogPlan {
    /** Mana from which on a tutor is spent on a piece that does not complete the combo yet. */
    private static final int MANA_FOR_FIRST_PIECE = 4;
    /** More creature tokens than needed to kill everybody through their blockers. */
    private static final int SPARE_TOKENS = 10;

    private static final int ARMY = 30;
    /** Tokens without power only pay for things; more of them just make the AI too slow to use them. */
    private static final int MANA_TOKENS = 80;
    /** What Finale of Devastation takes with X = 10; the loop refills the tokens with the next one that is made. */
    private static final int MANA_FOR_FINALE = 14;
    /** Cards that stay in the library when the AI's own permanents draw. */
    private static final int LIBRARY_LEFT = 15;
    private static final int MILL_LEFT = 25;
    /** The life that stays when an opponent punishes each draw. */
    static final int SAFE_LIFE = 10;
    /** From this power on, a piece may attack. */
    private static final int BIG = 10;

    private CatalogPlan() {
    }

    // ------------------------------------------------------------------------------------------------ the pieces

    /** How far the AI is with a combo. */
    private static final class Progress {
        private final List<Card> inHand = new ArrayList<>();
        private final List<Set<String>> missing = new ArrayList<>();
    }

    private static boolean fills(final Card c, final Set<String> slot) {
        return slot.contains(AiCardLists.normalize(c.getName()));
    }

    private static Card find(final Iterable<Card> cards, final Set<String> slot, final List<Card> used) {
        for (final String name : slot) { // in the order of the file: the better card first
            for (final Card c : cards) {
                if (!used.contains(c) && AiCardLists.normalize(c.getName()).equals(name)) {
                    return c;
                }
            }
        }
        return null;
    }

    private static Progress progress(final Player ai, final ComboCatalog.Entry e) {
        final Progress p = new Progress();
        final List<Card> used = new ArrayList<>();
        for (final Set<String> slot : e.slots) {
            Card c = find(ai.getCardsIn(ZoneType.Battlefield), slot, used);
            if (c == null) {
                c = find(ai.getCardsIn(ZoneType.Hand), slot, used);
                c = c == null ? find(ai.getCardsIn(ZoneType.Command), slot, used) : c;
                if (c != null) {
                    p.inHand.add(c);
                }
            }
            if (c == null) {
                final Card dead = find(ai.getCardsIn(ZoneType.Graveyard), slot, used);
                c = dead != null && (RecursionLoopPlan.comesBack(dead) || ReturnerLoopPlan.isReturner(dead)) ? dead : null;
            }
            if (c == null) {
                p.missing.add(slot);
            } else {
                used.add(c);
            }
        }
        return p;
    }

    /** The build combos that the AI's deck can make, the most complete first. */
    private static List<Progress> combos(final Player ai) {
        final List<Progress> result = new ArrayList<>();
        for (final ComboCatalog.Entry e : ComboCatalog.entries()) {
            if (e.build && e.assembledBy(ai.getAllCards())) {
                result.add(progress(ai, e));
            }
        }
        result.sort(Comparator.comparingInt((Progress p) -> p.missing.size()).thenComparingInt(p -> p.inHand.size()));
        return result;
    }

    /** Whether the card is the last piece of a combo of which the others are there for everybody to see. */
    static boolean completes(final Player player, final Card card) {
        final List<Card> seen = new ArrayList<>(player.getCardsIn(ZoneType.Battlefield));
        for (final Card c : player.getCardsIn(ZoneType.Graveyard)) {
            if (RecursionLoopPlan.comesBack(c) || ReturnerLoopPlan.isReturner(c)) {
                seen.add(c);
            }
        }
        for (final ComboCatalog.Entry e : ComboCatalog.entries()) {
            if (e.type != ComboCatalog.Type.LOCK && e.slots.size() > 1 && e.fillsSomeSlot(card)
                    && e.slots.stream().filter(slot -> seen.stream().noneMatch(c -> c != card && fills(c, slot))).allMatch(slot -> fills(card, slot))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPiece(final Player ai, final Card card) {
        for (final ComboCatalog.Entry e : ComboCatalog.entries()) {
            if (e.build && e.fillsSomeSlot(card) && e.assembledBy(ai.getAllCards())) {
                return true;
            }
        }
        return false;
    }

    /** The card to take from a search, or null if no combo misses one of them. */
    public static Card pick(final Player ai, final Iterable<Card> pool) {
        final Card finisher = BoardDrainPlan.missing(ai, pool);
        if (finisher != null) {
            return finisher;
        }
        final Card starter = ReturnerLoopPlan.starter(ai, pool);
        if (starter != null) {
            return starter;
        }
        final Card half = LifeDrawPlan.missing(ai, pool);
        if (half != null) {
            return half;
        }
        final Card evolves = evolves(ai, pool);
        if (evolves != null) {
            return evolves;
        }
        for (final Progress p : combos(ai)) {
            for (final Set<String> slot : p.missing) {
                final Card c = find(pool, slot, new ArrayList<>());
                if (c != null) {
                    return c;
                }
            }
        }
        return better(ai, pool);
    }

    /** With a combo in play, the better card of a slot than the one there: Scurry Oak's tokens attack, Broodscale's do not. */
    private static Card better(final Player ai, final Iterable<Card> pool) {
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            final Set<String> slot = e.slots.get(1);
            final Card there = find(ai.getCardsIn(ZoneType.Battlefield), slot, new ArrayList<>());
            final Card found = there == null ? null : find(pool, slot, new ArrayList<>());
            if (found != null && rank(slot, found) < rank(slot, there) && inPlay(ai, e.slots.get(0), there) != null) {
                return found;
            }
        }
        return null;
    }

    private static int rank(final Set<String> slot, final Card c) {
        return new ArrayList<>(slot).indexOf(AiCardLists.normalize(c.getName()));
    }

    /** What may be discarded: not a piece while something else will do, unless it is as good in the graveyard. */
    public static CardCollection withoutPieces(final Player ai, final CardCollection cards) {
        final CardCollection rest = new CardCollection(cards);
        rest.removeIf(c -> isPiece(ai, c) && !RecursionLoopPlan.comesBack(c) && !ReturnerLoopPlan.isReturner(c));
        return rest;
    }

    /**
     * With more to discard than there are other cards: those, and the pieces that the most complete combo can do without.
     * Without a combo or with enough other cards null.
     */
    public static CardCollection spares(final Player ai, final CardCollection cards, final int number) {
        final CardCollection spares = withoutPieces(ai, cards);
        final List<Progress> combos = combos(ai);
        if (PlayPoints.of(ai) == null || combos.isEmpty() || spares.size() >= number) {
            return null;
        }
        final CardCollection others = new CardCollection(cards);
        others.removeAll(spares);
        others.removeAll(combos.get(0).inHand);
        while (spares.size() < number && !others.isEmpty()) {
            final Card worst = ComputerUtilCard.getWorstAI(others);
            others.remove(worst);
            spares.add(worst);
        }
        return spares.size() < number ? null : spares;
    }

    // ------------------------------------------------------------------------------------------------ the spells

    static SpellAbility next(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai);
        final boolean plan = PlayPoints.of(ai) != null; // then only what completes the combo this turn goes first, see plays()
        final SpellAbility finish = finish(ai, candidates, approve);
        if (finish != null) {
            return finish;
        }
        final SpellAbility first = firstCounter(ai, candidates, approve);
        if (first != null) {
            return first;
        }
        final Card starter = ReturnerLoopPlan.starter(ai, ai.getCardsIn(ZoneType.Library));
        final SpellAbility search = starter == null ? null
                : castTutor(ai, List.of(starter), candidates, approve, (sa, piece) -> !plan || when(ai, sa, piece, 0) == PlayPoints.When.NOW);
        if (search != null) {
            return search;
        }
        for (final Progress p : combos(ai)) {
            final BiPredicate<SpellAbility, Card> inTime = (sa, found) -> !plan
                    || p.missing.size() == 1 && when(ai, sa, found, cost(p.inHand)) == PlayPoints.When.NOW;
            if (p.missing.isEmpty()) {
                final SpellAbility piece = plan && cost(p.inHand) > mana ? null : castPiece(ai, p, candidates, approve);
                if (piece != null) {
                    return piece;
                }
                final Card better = better(ai, ai.getCardsIn(ZoneType.Library));
                final SpellAbility tutor = better == null ? null : castTutor(ai, List.of(better), candidates, approve, (sa, found) -> true);
                if (tutor != null) {
                    return tutor;
                }
            } else if (p.missing.size() == 1 || p.missing.size() == 2 && mana >= MANA_FOR_FIRST_PIECE) {
                final SpellAbility tutor = castTutor(ai, wanted(ai, p), candidates, approve, inTime);
                if (tutor != null) {
                    return tutor;
                }
            }
        }
        return spend(ai, candidates, approve);
    }

    /**
     * For a deck with a plan (see {@link PlayPoints}): the plays that bring a combo closer without completing it this turn,
     * each piece of a whole combo and one tutor, ready to be cast.
     */
    static Map<SpellAbility, PlayPoints.When> plays(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        final Map<SpellAbility, PlayPoints.When> result = new IdentityHashMap<>();
        final Card starter = ReturnerLoopPlan.starter(ai, ai.getCardsIn(ZoneType.Library));
        if (starter != null) {
            castTutor(ai, List.of(starter), candidates, approve, (sa, piece) -> {
                result.put(sa, when(ai, sa, piece, 0));
                return true;
            });
        }
        final List<Progress> combos = combos(ai);
        for (final Progress p : combos) {
            if (p.missing.isEmpty()) {
                for (final Card c : p.inHand) {
                    final boolean soon = c.getCMC() <= ComputerUtilMana.getAvailableManaEstimate(ai)
                            && cost(p.inHand) - c.getCMC() <= PlayPoints.sources(ai) + 1;
                    candidates.stream().filter(sa -> sa.isSpell() && c.equals(sa.getHostCard()) && !sa.usesTargeting())
                            .forEach(sa -> result.put(withoutX(sa), soon ? PlayPoints.When.NEXT : PlayPoints.When.LATER));
                }
            }
        }
        // a piece in the hand goes first if a tutor for the other one can follow next turn
        for (final Progress p : combos) {
            for (final Card c : p.missing.size() == 1 ? p.inHand : List.<Card>of()) {
                if (c.getCMC() <= ComputerUtilMana.getAvailableManaEstimate(ai)) {
                    final PlayPoints.When when = findsNext(ai, p.missing.get(0), null, cost(p.inHand) - c.getCMC())
                            ? PlayPoints.When.NEXT : PlayPoints.When.LATER;
                    candidates.stream().filter(sa -> sa.isSpell() && c.equals(sa.getHostCard()) && !sa.usesTargeting())
                            .forEach(sa -> result.put(withoutX(sa), when));
                }
            }
        }
        for (final Progress p : combos) {
            if (result.keySet().stream().noneMatch(sa -> search(sa) != null) && (p.missing.size() == 1 || p.missing.size() == 2)) {
                final PlayPoints.When[] found = new PlayPoints.When[1];
                final SpellAbility tutor = castTutor(ai, wanted(ai, p), candidates, approve, (sa, piece) -> {
                    found[0] = p.missing.size() == 2
                            ? secondTutor(ai, p, sa, piece) ? PlayPoints.When.NEXT : PlayPoints.When.LATER
                            : when(ai, sa, piece, cost(p.inHand));
                    return true;
                });
                if (tutor != null) {
                    result.put(tutor, found[0]);
                }
            }
        }
        return result;
    }

    /** The Meathook Massacre as a piece: what counts is that it is in play, so nothing is paid for X. */
    static SpellAbility withoutX(final SpellAbility sa) {
        if (sa.getHostCard().isPermanent() && sa.costHasManaX() && sa.getXManaCostPaid() == null) {
            sa.setXManaCostPaid(0);
        }
        return sa;
    }

    private static int cost(final List<Card> cards) {
        return cards.stream().mapToInt(Card::getCMC).sum();
    }

    /** When the combo can be complete if the tutor is cast for this piece, and the other cards of the hand cost this much. */
    private static PlayPoints.When when(final Player ai, final SpellAbility tutor, final Card piece, final int rest) {
        final SpellAbility search = search(tutor);
        final boolean x = search.getParamOrDefault("ChangeType", "").contains("cmcLEX") && "Count$xPaid".equals(search.getSVar("X"));
        final int now = tutor.getHostCard().getCMC() + (x ? piece.getCMC() : 0);
        final int later = rest + ("Battlefield".equals(search.getParam("Destination")) ? 0 : piece.getCMC());
        if (now + later <= ComputerUtilMana.getAvailableManaEstimate(ai) + convoke(ai, tutor) && !"Library".equals(search.getParam("Destination"))) {
            return PlayPoints.When.NOW;
        }
        return later <= PlayPoints.sources(ai) + 1 ? PlayPoints.When.NEXT : PlayPoints.When.LATER;
    }

    /** The creatures that can help to pay for the spell, beyond those that make mana anyway. */
    private static int convoke(final Player ai, final SpellAbility sa) {
        return !sa.getHostCard().hasKeyword(Keyword.CONVOKE) ? 0 : (int) ai.getCreaturesInPlay().stream()
                .filter(c -> c.isUntapped() && c.getManaAbilities().isEmpty()).count();
    }

    /** With two pieces missing: whether another tutor in the hand finds the one that this tutor doesn't, and can be paid next turn. */
    private static boolean secondTutor(final Player ai, final Progress p, final SpellAbility first, final Card piece) {
        final Set<String> other = fills(piece, p.missing.get(0)) ? p.missing.get(1) : p.missing.get(0);
        return findsNext(ai, other, first.getHostCard(),
                cost(p.inHand) + ("Battlefield".equals(search(first).getParam("Destination")) ? 0 : piece.getCMC()));
    }

    /** Whether a tutor in the hand finds a card for the slot and can be paid next turn, together with what else has to be. */
    private static boolean findsNext(final Player ai, final Set<String> other, final Card except, final int firstLater) {
        final int mana = PlayPoints.sources(ai) + 1;
        for (final Card tutor : ai.getCardsIn(ZoneType.Hand)) {
            for (final SpellAbility sa : tutor.getSpellAbilities()) {
                if (tutor.equals(except) || !sa.isSpell() || search(sa) == null) {
                    continue;
                }
                sa.setActivatingPlayer(ai);
                final Integer x = sa.getXManaCostPaid();
                for (final Card c : ai.getCardsIn(ZoneType.Library)) {
                    if (!fills(c, other) || !prepare(ai, sa, c)) {
                        continue;
                    }
                    SacMarks.restore(ai);
                    final SpellAbility s = search(sa);
                    final boolean paysX = "Count$xPaid".equals(s.getSVar("X"));
                    final int price = tutor.getCMC() + (paysX || !"Battlefield".equals(s.getParam("Destination")) ? c.getCMC() : 0);
                    sa.setXManaCostPaid(x);
                    if (firstLater + price <= mana + convoke(ai, sa)) {
                        return true;
                    }
                }
                sa.setXManaCostPaid(x);
            }
        }
        return false;
    }

    /**
     * With a crowd of mana tokens, in which the usual evaluation of a play takes too long: casts what is in the hand,
     * and digs for what wins.
     */
    private static SpellAbility spend(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (tokens(ai, false) < (loopIsReady(ai) ? MANA_FOR_FINALE : ARMY)) {
            return null;
        }
        for (final SpellAbility sa : candidates) {
            final boolean cast = sa.isSpell() && sa.getHostCard().isPermanent() && sa.getHostCard().isInZone(ZoneType.Hand) && !sa.usesTargeting();
            final boolean dig = sa.isActivatedAbility() && sa.getPayCosts().hasOnlySpecificCostType(CostPartMana.class)
                    && draws(sa) && !sa.usesTargeting() && ai.getCardsIn(ZoneType.Library).size() > LIBRARY_LEFT;
            sa.setActivatingPlayer(ai);
            if ((cast || dig) && !emptiesLibrary(ai, sa) && approve.test(sa)) {
                VetoLog.note(ai, "build | spends tokens on " + sa.getHostCard().getName());
                return sa;
            }
        }
        return null;
    }

    /**
     * Token maker and feeder are both in play, but nothing has started the loop: the maker's own ability for a counter
     * (Basking Broodscale adapts), a creature that makes it evolve (Scurry Oak), or one that brings a token (for Rosie Cotton).
     */
    private static SpellAbility firstCounter(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (ai.getGame().isSimulationCopy()) {
            return null;
        }
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            final Card maker = find(ai.getCardsIn(ZoneType.Battlefield), e.slots.get(1), new ArrayList<>());
            final Card feeder = maker == null ? null : inPlay(ai, e.slots.get(0), maker);
            if (feeder == null || enough(ai, maker)) {
                continue;
            }
            final boolean onTokens = feeder.getTriggers().stream().anyMatch(t -> t.getMode() == TriggerType.TokenCreated);
            final List<SpellAbility> starts = new ArrayList<>();
            for (final SpellAbility sa : candidates) {
                final Card host = sa == null ? null : sa.getHostCard();
                if (host == null || sa.usesTargeting()) {
                    continue;
                }
                final boolean adapts = host.equals(maker) && sa.isActivatedAbility() && sa.getApi() == ApiType.PutCounter
                        && (!sa.hasParam("Adapt") || maker.getCounters(CounterEnumType.P1P1) == 0);
                final boolean evolves = sa.isSpell() && host.isCreature() && evolves(maker, host);
                final boolean brings = onTokens && sa.isSpell() && host.isPermanent() && host.getTriggers().stream().anyMatch(t ->
                        t.getMode() == TriggerType.ChangesZone && "Card.Self".equals(t.getParam("ValidCard"))
                                && "Battlefield".equals(t.getParam("Destination")) && t.ensureAbility() != null
                                && t.ensureAbility().getApi() == ApiType.Token);
                if (adapts || evolves || brings) {
                    starts.add(sa);
                }
            }
            starts.sort(Comparator.comparingInt(sa -> sa.isSpell() ? sa.getHostCard().getCMC() : 0));
            for (final SpellAbility sa : starts) {
                sa.setActivatingPlayer(ai);
                if (approve.test(sa)) {
                    VetoLog.note(ai, "build | " + sa.getHostCard().getName() + " starts the loop");
                    return sa;
                }
            }
            final Card found = evolves(ai, ai.getCardsIn(ZoneType.Library));
            final SpellAbility tutor = found == null ? null : castTutor(ai, evolving(ai, ai.getCardsIn(ZoneType.Library)), candidates, approve,
                    (sa, piece) -> isSearch(sa) && "Battlefield".equals(sa.getParam("Destination")));
            if (tutor != null) {
                return tutor;
            }
        }
        return null;
    }

    private static boolean evolves(final Card maker, final Card c) {
        return maker.hasKeyword(Keyword.EVOLVE) && c.isCreature()
                && (c.getNetPower() > maker.getNetPower() || c.getNetToughness() > maker.getNetToughness());
    }

    /** With the loop in play but not started: the creatures that make the token maker evolve, the cheapest first. */
    private static List<Card> evolving(final Player ai, final Iterable<Card> pool) {
        final List<Card> result = new ArrayList<>();
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            final Card maker = find(ai.getCardsIn(ZoneType.Battlefield), e.slots.get(1), new ArrayList<>());
            if (maker != null && maker.hasKeyword(Keyword.EVOLVE) && inPlay(ai, e.slots.get(0), maker) != null && !enough(ai, maker)) {
                for (final Card c : pool) {
                    if (evolves(maker, c) && !result.contains(c)) {
                        result.add(c);
                    }
                }
            }
        }
        result.sort(Comparator.comparingInt(Card::getCMC));
        return result;
    }

    private static Card evolves(final Player ai, final Iterable<Card> pool) {
        final List<Card> found = evolving(ai, pool);
        return found.isEmpty() ? null : found.get(0);
    }

    private static boolean draws(final SpellAbility sa) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.Draw) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the play makes the AI draw, also through its own permanents (The Great Henge), while its library is nearly
     * empty, or while an opponent punishes each draw and the loop is there or the life is low.
     */
    private static boolean blinks(final SpellAbility sa) {
        return PlayPoints.of(sa.getHostCard().getController()) != null && sa.getApi() == ApiType.ChangeZone
                && "Battlefield".equals(sa.getParam("Origin")) && "Exile".equals(sa.getParam("Destination"))
                && sa.getSubAbility() != null && sa.getSubAbility().getApi() == ApiType.ChangeZone;
    }

    private static boolean emptiesLibrary(final Player ai, final SpellAbility sa) {
        if (!ai.equals(sa.getHostCard().getController()) || !draws(sa) && !(sa.isSpell() && sa.getHostCard().isCreature()) && !blinks(sa)) {
            return false;
        }
        if (ai.getCardsIn(ZoneType.Library).size() > LIBRARY_LEFT
                && (lifePerDraw(ai) == 0 || !loopIsReady(ai) && ai.getLife() > SAFE_LIFE)) {
            return false;
        }
        return draws(sa) || ownDraws(ai);
    }

    /**
     * Whether the spell is of no more use, but can cost the AI its last cards: creatures that draw for each counter (Danny Pink)
     * with an army of tokens in play, and what mills the AI when not much is left.
     */
    private static boolean ruinsLibrary(final Player ai, final SpellAbility sa) {
        if (sa.getApi() == ApiType.Mill && "You".equals(sa.getParam("Defined"))) {
            return ai.getCardsIn(ZoneType.Library).size() <= MILL_LEFT;
        }
        return tokens(ai, true) + tokens(ai, false) >= ARMY && sa.getHostCard().getStaticAbilities().stream()
                .anyMatch(st -> st.hasParam("AddTrigger") && sa.getHostCard().getSVar(st.getParam("AddTrigger")).startsWith("Mode$ Counter"));
    }

    /** Whether something of the AI draws a card for each creature that is cast or enters. */
    private static boolean ownDraws(final Player ai) {
        return ai.getCardsIn(ZoneType.Battlefield).stream().flatMap(c -> c.getTriggers().stream())
                .anyMatch(t -> (t.getMode() == TriggerType.SpellCast || t.getMode() == TriggerType.ChangesZone
                        && "Battlefield".equals(t.getParam("Destination")) && !"Card.Self".equals(t.getParam("ValidCard")))
                        && t.ensureAbility() != null && draws(t.ensureAbility()));
    }

    /** Whether every opponent loses at their next draw: from here on another play could only draw the own library empty. */
    public static boolean onlyWaits(final Player ai) {
        return PlayPoints.of(ai) != null && ai.getGame().getPhaseHandler().isPlayerTurn(ai) && !ai.getOpponents().isEmpty()
                && ai.getOpponents().stream().allMatch(p -> p.getCardsIn(ZoneType.Library).isEmpty());
    }

    /** Whether the tokens can attack and kill everybody now: nothing else is played before that, as it only draws and takes time. */
    public static boolean attacksNow(final Player ai) {
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        if (!ph.is(PhaseType.MAIN1, ai) || !ai.getGame().getStack().isEmpty() || tokens(ai, true) < ARMY) {
            return false;
        }
        return ai.getCreaturesInPlay().stream().filter(c -> c.isToken() && c.getNetPower() > 0 && CombatUtil.canAttack(c)).count()
                >= attackersNeeded(ai);
    }

    /**
     * Whether a counter on each creature would let the tokens without power (Eldrazi Spawn) attack and kill everybody now:
     * without it the loop with Basking Broodscale has one attacker, and needs a turn for each opponent.
     */
    private static boolean growsToKill(final Player ai) {
        if (PlayPoints.of(ai) == null || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN1, ai) || tokens(ai, false) < ARMY) {
            return false;
        }
        final long ready = ai.getCreaturesInPlay().stream().filter(c -> c.isToken() && !c.isSick() && c.isUntapped()).count();
        return ready >= attackersNeeded(ai) && ai.getCreaturesInPlay().stream()
                .filter(c -> c.isToken() && c.getNetPower() > 0 && CombatUtil.canAttack(c)).count() < attackersNeeded(ai);
    }

    /** Whether the card can put a counter on each of the AI's creatures as another one enters (Galadriel, Light of Valinor). */
    private static boolean growsAll(final Card c) {
        return c.getTriggers().stream().anyMatch(t -> t.getMode() == TriggerType.ChangesZone && t.ensureAbility() != null
                && "Battlefield".equals(t.getParam("Destination")) && t.getParamOrDefault("ValidCard", "").startsWith("Creature.Other")
                && t.ensureAbility().getAdditionalAbilityList("Choices").stream().anyMatch(CatalogPlan::growsAll));
    }

    private static boolean growsAll(final SpellAbility mode) {
        return mode.getApi() == ApiType.PutCounterAll && "Creature.YouCtrl".equals(mode.getParam("ValidCards"));
    }

    /** The mode with the counters, if it wins now, or null. */
    public static AbilitySub growMode(final Player ai, final List<AbilitySub> modes) {
        return growsToKill(ai) ? modes.stream().filter(CatalogPlan::growsAll).findFirst().orElse(null) : null;
    }

    /** With enough tokens without power: the card that lets them grow, then a creature that sets it off. */
    static SpellAbility grow(final Player ai, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        if (!growsToKill(ai)) {
            return null;
        }
        final boolean there = ai.getCreaturesInPlay().stream().anyMatch(CatalogPlan::growsAll);
        SpellAbility best = null;
        for (final SpellAbility sa : candidates) {
            if (sa == null || !sa.isSpell() || !sa.getHostCard().isCreature() || !ai.equals(sa.getHostCard().getController())
                    || !there && !growsAll(sa.getHostCard())) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if ((best == null || sa.getHostCard().getCMC() < best.getHostCard().getCMC()) && approve.test(sa)) {
                best = sa;
            }
        }
        if (best != null) {
            VetoLog.note(ai, "grow | " + best.getHostCard().getName());
        }
        return best;
    }

    /** Whether it gives all creatures haste (Concordant Crossroads): it waits for the army, as it helps the opponents too. */
    private static boolean givesHaste(final SpellAbility sa) {
        return sa.getHostCard().isPermanent() && sa.getHostCard().getStaticAbilities().stream().anyMatch(st ->
                "Haste".equals(st.getParam("AddKeyword")) && st.getParamOrDefault("Affected", "").startsWith("Creature"));
    }

    /** With an army of tokens that came this turn: what gives them haste (Concordant Crossroads). */
    private static SpellAbility finish(final Player ai, final List<SpellAbility> candidates,
                                       final Predicate<SpellAbility> approve) {
        if (tokens(ai, true) + tokens(ai, false) < ARMY || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN1)) {
            return null;
        }
        for (final SpellAbility sa : candidates) {
            if (sa == null || !sa.isSpell() || !ai.equals(sa.getHostCard().getController()) || sa.usesTargeting()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (givesHaste(sa) && approve.test(sa)) {
                return sa;
            }
        }
        return null;
    }

    /** Whether a piece has to stay out of combat: it is worth more than its attack until there is an army. */
    public static boolean staysHome(final Player ai, final Card c) {
        return c.getNetPower() < BIG && tokens(ai, true) < ARMY && !c.isCommander() && isPiece(ai, c);
    }

    /** Whether the mode would put counters on so many creatures that the cards drawn for them (Danny Pink) empty the library. */
    public static boolean drawsTooMuch(final Player ai, final SpellAbility mode) {
        if (mode.getApi() == ApiType.PutCounterAll) {
            final long drawn = drawnForCounters(ai); // and more by the time it resolves, if a loop comes first
            return drawn > 0 && (loopIsReady(ai) || drawn > safeDraws(ai));
        }
        return draws(mode) && loopIsReady(ai) && lifePerDraw(ai) > 0;
    }

    /** The cards drawn when each creature gets a counter. */
    private static long drawnForCounters(final Player ai) {
        return ai.getCreaturesInPlay().stream().filter(c -> c.getTriggers().stream().anyMatch(t -> t.getMode().name().startsWith("Counter")
                && t.ensureAbility() != null && t.ensureAbility().getApi() == ApiType.Draw)).count();
    }

    /** The life the AI loses for each card it draws (Orcish Bowmasters, Sheoldred, the Apocalypse). */
    static int lifePerDraw(final Player ai) {
        int life = 0;
        for (final Player opp : ai.getOpponents()) {
            for (final Card c : opp.getCardsIn(ZoneType.Battlefield)) {
                for (final Trigger t : c.getTriggers()) {
                    if (t.getMode() == TriggerType.Drawn && t.getParamOrDefault("ValidCard", "").contains("Opp")) {
                        for (SpellAbility sa = t.ensureAbility(); sa != null; sa = sa.getSubAbility()) {
                            final String amount = sa.getApi() == ApiType.DealDamage ? sa.getParam("NumDmg")
                                    : sa.getApi() == ApiType.LoseLife ? sa.getParam("LifeAmount") : null;
                            life += amount == null ? 0 : amount.matches("\\d+") ? Integer.parseInt(amount) : 1;
                        }
                    }
                }
            }
        }
        return life;
    }

    private static int safeDraws(final Player ai) {
        final int cards = ai.getCardsIn(ZoneType.Library).size() - LIBRARY_LEFT;
        final int life = lifePerDraw(ai);
        return Math.max(0, life == 0 ? cards : Math.min(cards, (ai.getLife() - SAFE_LIFE) / life));
    }

    /** Whether a token maker and the card that feeds it are both in play. */
    private static boolean loopIsReady(final Player ai) {
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            final Card maker = find(ai.getCardsIn(ZoneType.Battlefield), e.slots.get(1), new ArrayList<>());
            if (maker != null && inPlay(ai, e.slots.get(0), maker) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a counter for each creature waits on the stack that would draw too much if there were more of them. The loop
     * stops until it has resolved, and goes on with the counter that the token maker gets from it.
     */
    private static boolean waitsForCounters(final Player ai) {
        for (final SpellAbilityStackInstance si : ai.getGame().getStack()) {
            if (ai.equals(si.getActivatingPlayer())) {
                for (SpellAbility sa = si.getSpellAbility(); sa != null; sa = sa.getSubAbility()) {
                    if (sa.getApi() == ApiType.PutCounterAll) {
                        final long drawn = drawnForCounters(ai);
                        return drawn > 0 && drawn + 1 >= safeDraws(ai);
                    }
                }
            }
        }
        return false;
    }

    /** The pieces of the hand in slot order. One that is too dear does not hold up the others. */
    private static SpellAbility castPiece(final Player ai, final Progress p, final List<SpellAbility> candidates,
                                          final Predicate<SpellAbility> approve) {
        for (final Card c : p.inHand) {
            for (final SpellAbility sa : candidates) {
                if (sa != null && sa.isSpell() && c.equals(sa.getHostCard()) && !sa.usesTargeting()) {
                    sa.setActivatingPlayer(ai);
                    withoutX(sa);
                    if (approve.test(sa)) {
                        VetoLog.note(ai, "build | " + c.getName());
                        return sa;
                    }
                }
            }
        }
        return null;
    }

    /** The search that casting the spell makes: the spell itself, or the trigger of the creature as it enters. */
    static SpellAbility search(final SpellAbility sa) {
        if (isSearch(sa)) {
            return sa;
        }
        if (sa.getApi() == ApiType.Charm && sa.isSpell()) {
            return searchMode(CharmEffect.makePossibleOptions(sa));
        }
        if (sa.getHostCard().isCreature()) {
            for (final Trigger t : sa.getHostCard().getTriggers()) {
                if (t.getMode() == TriggerType.ChangesZone && "Card.Self".equals(t.getParam("ValidCard"))
                        && "Battlefield".equals(t.getParam("Destination")) && isSearch(t.ensureAbility())) {
                    return t.ensureAbility();
                }
            }
        }
        return null;
    }

    public static boolean isSearch(final SpellAbility sa) {
        if (sa == null || sa.getApi() != ApiType.ChangeZone || !"Library".equals(sa.getParam("Origin"))) {
            return false;
        }
        final String to = sa.getParam("Destination");
        return "Battlefield".equals(to) || "Hand".equals(to) || "Library".equals(to) && "0".equals(sa.getParam("LibraryPosition"));
    }

    /** The mode of a charm that searches for a card and puts it into the hand (Archdruid's Charm), or null. */
    private static SpellAbility searchMode(final Iterable<? extends SpellAbility> modes) {
        for (final SpellAbility mode : modes) {
            if (mode.getApi() == ApiType.ChangeZone && "Library".equals(mode.getParam("Origin")) && !mode.hasParam("Defined")) {
                for (SpellAbility sub = mode.getSubAbility(); sub != null; sub = sub.getSubAbility()) {
                    if (sub.getApi() == ApiType.ChangeZone && "Library".equals(sub.getParam("Origin")) && "Hand".equals(sub.getParam("Destination"))) {
                        return mode;
                    }
                }
            }
        }
        return null;
    }

    /** The mode to choose if it finds what a combo misses, or null. */
    public static <T extends SpellAbility> T tutorMode(final Player ai, final List<T> modes) {
        final SpellAbility mode = PlayPoints.of(ai) == null ? null : searchMode(modes);
        if (mode == null || pick(ai, CardLists.getValidCards(ai.getCardsIn(ZoneType.Library), mode.getParam("ChangeType"), ai, mode.getHostCard(), mode)) == null) {
            return null;
        }
        return modes.stream().filter(m -> m == mode).findFirst().orElse(null);
    }

    /** The tutor that finds the card and leaves the mana to cast it this turn, or null. */
    static SpellAbility castTutorNow(final Player ai, final Card card, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        return castTutor(ai, List.of(card), candidates, approve, (sa, piece) -> when(ai, sa, piece, 0) == PlayPoints.When.NOW);
    }

    /** The tutor that finds the card, whenever it can be cast, or null. */
    static SpellAbility castTutorFor(final Player ai, final Card card, final List<SpellAbility> candidates, final Predicate<SpellAbility> approve) {
        return castTutor(ai, List.of(card), candidates, approve, (sa, piece) -> true);
    }

    private static SpellAbility castTutor(final Player ai, final List<Card> pieces, final List<SpellAbility> candidates,
                                          final Predicate<SpellAbility> approve, final BiPredicate<SpellAbility, Card> inTime) {
        final List<SpellAbility> tutors = new ArrayList<>();
        for (final SpellAbility sa : candidates) {
            if (sa != null && sa.isSpell() && ai.equals(sa.getHostCard().getController()) && search(sa) != null) {
                tutors.add(sa);
            }
        }
        // straight into play before into the hand, and the cheap one first
        tutors.sort(Comparator.comparing((SpellAbility sa) -> !"Battlefield".equals(search(sa).getParam("Destination")))
                .thenComparingInt(sa -> sa.getHostCard().getCMC()));
        for (final SpellAbility sa : tutors) {
            for (final Card piece : pieces) {
                if (prepare(ai, sa, piece) && approve.test(sa) && inTime.test(sa, piece)) {
                    VetoLog.note(ai, "build | " + sa.getHostCard().getName() + " for " + piece.getName());
                    return sa;
                }
                SacMarks.restore(ai);
            }
        }
        return null;
    }

    /** The cards of the library that a combo misses, the better ones of a slot first. */
    private static List<Card> wanted(final Player ai, final Progress p) {
        final List<Card> result = new ArrayList<>();
        for (final Set<String> slot : p.missing) {
            Card c = find(ai.getCardsIn(ZoneType.Library), slot, result);
            while (c != null) {
                result.add(c);
                c = find(ai.getCardsIn(ZoneType.Library), slot, result);
            }
        }
        return result;
    }

    /** Whether the tutor can find the piece; sets the X or marks the creature to sacrifice that it takes. */
    private static boolean prepare(final Player ai, final SpellAbility sa, final Card piece) {
        final SpellAbility search = search(sa);
        final String type = search.getParamOrDefault("ChangeType", "Card");
        final boolean equal = type.contains("cmcEQX");
        sa.setActivatingPlayer(ai);
        if (!equal && !type.contains("cmcLEX")) {
            return piece.isValid(type.split(","), ai, search.getHostCard(), search)
                    && (!sa.getPayCosts().hasSpecificCostType(CostSacrifice.class) || sacrifice(ai, c -> true)); // Diabolic Intent
        }
        // "Creature.Green+cmcLEX" without the part about X
        final String rest = type.replaceAll("cmc(LE|EQ)X\\+?", "").replaceAll("[.+]$", "");
        if (!piece.isValid(rest.split(","), ai, search.getHostCard(), search)) {
            return false;
        }
        final String x = search.getSVar("X");
        if (x.equals("Count$xPaid")) {
            sa.setXManaCostPaid(piece.getCMC());
            return true;
        }
        if (!x.startsWith("Sacrificed$CardManaCost")) {
            return false;
        }
        final int more = x.contains("/Plus.") ? Integer.parseInt(x.substring(x.indexOf("/Plus.") + 6)) : 0;
        return sacrifice(ai, c -> equal ? c.getCMC() + more == piece.getCMC() : c.getCMC() + more >= piece.getCMC());
    }

    /** Marks the creature that is missed least for the cost of the tutor: no piece, except one that comes back. */
    private static boolean sacrifice(final Player ai, final Predicate<Card> fits) {
        Card victim = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (fits.test(c) && !c.isCommander() && (!isPiece(ai, c) || RecursionLoopPlan.comesBack(c))
                    && (victim == null || ComputerUtilCard.evaluateCreature(c) < ComputerUtilCard.evaluateCreature(victim))) {
                victim = c;
            }
        }
        if (victim != null) {
            SacMarks.mark(victim);
        }
        return victim != null;
    }

    /** A tutor that puts a creature into play waits for a piece, instead of taking whatever the mana allows. */
    static boolean held(final Player ai, final SpellAbility sa) {
        if (sa != null && sa.isSpell() && ai.equals(sa.getHostCard().getController()) && PlayPoints.of(ai) != null
                && (ruinsLibrary(ai, sa) || givesHaste(sa) && !combos(ai).isEmpty() && tokens(ai, true) + tokens(ai, false) < ARMY)) {
            return true;
        }
        if (sa != null && sa.getHostCard() != null && emptiesLibrary(ai, sa) && !combos(ai).isEmpty()) {
            return true;
        }
        if (sa == null || !sa.isSpell() || !isSearch(sa) || !"Battlefield".equals(sa.getParam("Destination"))
                || !ai.equals(sa.getHostCard().getController())) {
            return false;
        }
        final List<Progress> combos = combos(ai);
        return !combos.isEmpty() && !combos.get(0).missing.isEmpty() && pick(ai, ai.getCardsIn(ZoneType.Library)) != null;
    }

    // ------------------------------------------------------------------------------------------------ the triggers

    private static Card inPlay(final Player ai, final Set<String> slot, final Card not) {
        final List<Card> used = new ArrayList<>();
        used.add(not);
        return find(ai.getCardsIn(ZoneType.Battlefield), slot, used);
    }

    /** Aims a trigger that has an aim line at a card in play, until there are enough tokens. @return whether it did */
    public static boolean aim(final Player ai, final SpellAbility trigger) {
        final SpellAbility sa = trigger instanceof WrappedAbility w ? w.getWrappedAbility() : trigger;
        if (sa == null || sa.getHostCard() == null || !sa.usesTargeting() || ai.getGame().isSimulationCopy()) {
            return false;
        }
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            final Card target = fills(sa.getHostCard(), e.slots.get(0)) ? inPlay(ai, e.slots.get(1), sa.getHostCard()) : null;
            if (target != null && sa.canTarget(target) && !enough(ai, target)) {
                sa.resetTargets();
                return sa.getTargets().add(target);
            }
        }
        return false;
    }

    /**
     * While the loop makes mana (Basking Broodscale): an instant that searches for the maker of attackers (Scurry Oak), so
     * that the trigger on the stack goes on with that one. Once the loop has stopped nothing would start it again.
     */
    public static SpellAbility response(final Player ai, final SpellAbility top, final List<SpellAbility> candidates,
                                        final Predicate<SpellAbility> approve) {
        if (!top.isTrigger() || ai.getGame().isSimulationCopy() || tokens(ai, false) < ARMY) {
            return null;
        }
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            if (fills(top.getHostCard(), e.slots.get(0))) {
                final Card better = better(ai, ai.getCardsIn(ZoneType.Library));
                return better == null ? null : castTutor(ai, List.of(better), candidates, approve,
                        (sa, piece) -> "Battlefield".equals(search(sa).getParam("Destination")) && isSearch(sa));
            }
        }
        return null;
    }

    /** The answer to the optional trigger of a card that is aimed at (yes until there are enough tokens), or null. */
    public static Boolean goOn(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (host == null || sa.getApi() != ApiType.Token || ai.getGame().isSimulationCopy()) {
            return null;
        }
        for (final ComboCatalog.Entry e : ComboCatalog.aims()) {
            if (fills(host, e.slots.get(1)) && inPlay(ai, e.slots.get(0), host) != null) {
                ai.getGame().getStack().clearTriggerRepeats(); // going on is a choice, so the loop is no draw (CR 104.4b)
                return !enough(ai, host);
            }
        }
        return null;
    }

    private static int tokens(final Player ai, final boolean attackers) {
        int tokens = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            tokens += c.isToken() && c.getBasePower() > 0 == attackers ? 1 : 0;
        }
        return tokens;
    }

    /** The attackers that kill everybody through their blockers. */
    private static int attackersNeeded(final Player ai) {
        int needed = 0;
        for (final Player opp : ai.getOpponents()) {
            needed += Math.max(0, opp.getLife()) + opp.getCreaturesInPlay().size();
        }
        return needed;
    }

    /** Whether the tokens of this maker are enough to kill everybody, or to pay for anything. */
    private static boolean enough(final Player ai, final Card maker) {
        if (waitsForCounters(ai) || ai.getLife() <= SAFE_LIFE && ownDraws(ai) && lifePerDraw(ai) > 0) {
            return true;
        }
        final boolean attackers = maker.getTriggers().stream().map(Trigger::ensureAbility)
                .noneMatch(sa -> sa != null && sa.getParamOrDefault("TokenScript", "").matches("[^_]+_0_.*"));
        final int army = attackersNeeded(ai) * 3 / 2 + SPARE_TOKENS;
        final boolean grow = ai.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command, ZoneType.Hand)).stream().anyMatch(CatalogPlan::growsAll);
        return tokens(ai, attackers) >= (attackers ? army : grow ? Math.max(army, MANA_TOKENS) : MANA_TOKENS);
    }
}
