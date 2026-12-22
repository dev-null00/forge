package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.ai.PlayerControllerAi;
import forge.ai.LobbyPlayerAi;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameStage;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.cost.Cost;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.localinstance.properties.ForgeConstants;
import forge.util.CardScriptNames;
import forge.util.FileUtil;

/** The plans of the decks (ai-plans): their points count in the comparison of the plays, and are no orders. */
public class PlayPointsTest extends AITest {
    private static final String GALADRIEL = "Galadriel, Light of Valinor";
    private static final String SEFRIS = "Sefris of the Hidden Ways";

    private Game game;
    private Player ai;
    private Player opp;

    private void setUp(final String commander, final String land, final int lands, final String... hand) {
        setUp(initAndCreateGame(), commander, land, lands, hand);
    }

    private static Game table() {
        final List<RegisteredPlayer> players = new ArrayList<>();
        for (final String name : new String[] {"p2", "p1", "p3", "p4"}) {
            players.add(new RegisteredPlayer(new Deck()).setPlayer(new LobbyPlayerAi(name, null)));
        }
        final GameRules rules = new GameRules(GameType.Constructed);
        final Game result = new Game(players, rules, new Match(rules, players, "Test"));
        result.setAge(GameStage.Play);
        return result;
    }

    private void setUp(final Game newGame, final String commander, final String land, final int lands, final String... hand) {
        game = newGame;
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (final Player p : game.getPlayers()) {
            p.setLife(40, null);
            for (int i = 0; i < 40; i++) {
                addCardToZone("Wastes", p, ZoneType.Library);
            }
        }
        ai.addCommander(addCardToZone(commander, ai, ZoneType.Command));
        addCards(land, lands, ai);
        for (final String name : hand) {
            addCardToZone(name, ai, ZoneType.Hand);
        }
    }

    /** Plays the AI's turn, and says what it cast. */
    private List<String> runTurn() {
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final List<String> cast = new ArrayList<>();
        for (int i = 0; i < 4000 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; i++) {
            game.getPhaseHandler().mainLoopStep();
            final SpellAbility top = game.getStack().isEmpty() ? null : game.getStack().peekAbility();
            if (top != null && top.isSpell() && ai.equals(top.getActivatingPlayer())
                    && (cast.isEmpty() || !cast.get(cast.size() - 1).equals(top.getHostCard().getName()))) {
                cast.add(top.getHostCard().getName());
            }
        }
        return cast;
    }

    private boolean inPlay(final String name) {
        return !ai.getCardsIn(ZoneType.Battlefield, name).isEmpty();
    }

    // ------------------------------------------------------------------------------------------------ Galadriel

    private void pieces() {
        for (final String name : new String[] {"Scurry Oak", "Basking Broodscale", "Rosie Cotton of South Lane", "Mighty Mutanimals"}) {
            addCardToZone(name, ai, ZoneType.Library);
        }
    }

    @Test(timeOut = 120000)
    public void rampBeforeAnEarlyTutor() {
        setUp(GALADRIEL, "Savannah", 4, "Eladamri's Call", "Bloom Tender");
        pieces();
        final List<String> cast = runTurn();
        AssertJUnit.assertEquals("" + cast, "Bloom Tender", cast.isEmpty() ? null : cast.get(0));
    }

    @Test(timeOut = 120000)
    public void theCommanderBeforeAnEarlyTutor() {
        setUp(GALADRIEL, "Savannah", 4, "Recruiter of the Guard");
        addCard("Tropical Island", ai);
        pieces();
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("Galadriel: " + cast, inPlay(GALADRIEL));
    }

    @Test(timeOut = 120000)
    public void theTutorThatCompletesTheComboGoesFirst() {
        setUp(GALADRIEL, "Savannah", 5, "Eldritch Evolution");
        pieces();
        addCard("Rosie Cotton of South Lane", ai);
        addCard("Llanowar Elves", ai);
        final List<String> cast = runTurn();
        AssertJUnit.assertEquals("" + cast, "Eldritch Evolution", cast.isEmpty() ? null : cast.get(0));
    }

    @Test(timeOut = 120000)
    public void aWinIsBetterThanPoints() {
        setUp(GALADRIEL, "Taiga", 1, "Birds of Paradise", "Lightning Bolt");
        opp.setLife(3, null);
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("Lightning Bolt wins: " + cast, opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void aClearlyBetterPlayBeatsThePoints() {
        setUp(GALADRIEL, "Taiga", 3, "Llanowar Elves", "Anger of the Gods");
        addCards("Watchwolf", 5, opp);
        ai.setLife(12, null);
        final List<String> cast = runTurn();
        AssertJUnit.assertEquals("the wipe: " + cast, "Anger of the Gods", cast.isEmpty() ? null : cast.get(0));
    }

    @Test
    public void theLandForASpellOfThisTurnIsUntapped() {
        // turn 1 of a recorded game: Raffine's Tower was fetched with Hedron Crab in the hand
        setUp(SEFRIS, "Swamp", 0, "Hedron Crab", "Reanimate", "Warren Soultrader");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final List<Card> lands = List.of(addCardToZone("Raffine's Tower", ai, ZoneType.Library), addCardToZone("Watery Grave", ai, ZoneType.Library));
        AssertJUnit.assertEquals("Watery Grave", LandPick.forHand(ai, lands).getName());
        setUp(SEFRIS, "Swamp", 0, "Victimize", "Altar of Dementia");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final List<Card> later = List.of(addCardToZone("Watery Grave", ai, ZoneType.Library), addCardToZone("Raffine's Tower", ai, ZoneType.Library));
        AssertJUnit.assertEquals("nothing to cast yet", "Raffine's Tower", LandPick.forHand(ai, later).getName());
    }

    @Test
    public void noManaForACardBeforeTheMainPhase() {
        // turn 9 of a recorded game: {2} for the Pilferer, and Altar of Dementia and Karmic Guide couldn't both be cast
        setUp(SEFRIS, "Scrubland", 7, "Altar of Dementia", "Karmic Guide");
        final SpellAbility draw = addCard("Ghostly Pilferer", ai).getTriggers().get(0).ensureAbility();
        draw.setActivatingPlayer(ai);
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        AssertJUnit.assertTrue(PlayPoints.needsMana(ai, draw));
        setUp(SEFRIS, "Scrubland", 7, "Karmic Guide");
        final SpellAbility spare = addCard("Ghostly Pilferer", ai).getTriggers().get(0).ensureAbility();
        spare.setActivatingPlayer(ai);
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        AssertJUnit.assertFalse("two to spare", PlayPoints.needsMana(ai, spare));
    }

    @Test
    public void theTaxIsNotPaidWithManaForTheHand() {
        setUp(SEFRIS, "Scrubland", 7, "Altar of Dementia", "Karmic Guide");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final SpellAbility tithe = addCard("Smothering Tithe", opp).getTriggers().get(0).ensureAbility();
        tithe.setActivatingPlayer(opp);
        AssertJUnit.assertTrue(PlayPoints.refusesTax(ai, tithe, new Cost("2", false)));
        final SpellAbility pact = addCardToZone("Pact of Negation", ai, ZoneType.Hand).getFirstSpellAbility();
        AssertJUnit.assertFalse("never the cost of a Pact", PlayPoints.refusesTax(ai, pact, new Cost("3 U U", false)));
    }

    private boolean counters(final String counterspell, final String spell, final Card target) {
        final SpellAbility top = addCardToZone(spell, opp, ZoneType.Hand).getFirstSpellAbility();
        top.setActivatingPlayer(opp);
        if (target != null) {
            top.getTargets().add(target);
        }
        game.getStack().add(top);
        final SpellAbility counter = addCardToZone(counterspell, ai, ZoneType.Hand).getFirstSpellAbility();
        counter.setActivatingPlayer(ai);
        return !CounterPlan.wasted(ai, counter);
    }

    /** What the AI does with this card in its hand while the opponent's spell is on the stack. */
    private boolean answers(final String counterspell, final String spell) {
        addCardToZone(counterspell, ai, ZoneType.Hand);
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        final SpellAbility top = addCardToZone(spell, opp, ZoneType.Hand).getFirstSpellAbility();
        top.setActivatingPlayer(opp);
        game.getStack().add(top);
        final List<SpellAbility> chosen = ai.getController().chooseSpellAbilityToPlay();
        return chosen != null && !chosen.isEmpty();
    }

    @Test(timeOut = 120000)
    public void theRuleCountsWhereTheAnswerIsChosen() {
        // the rule was there, but counterspells are chosen in two other places
        setUp(GALADRIEL, "Tropical Island", 4);
        addCard(GALADRIEL, ai);
        AssertJUnit.assertFalse("not for Candlekeep Sage", answers("Counterspell", "Candlekeep Sage"));
        setUp(GALADRIEL, "Tropical Island", 4);
        addCard("Scurry Oak", opp);
        AssertJUnit.assertTrue("for the last piece of a combo", answers("Counterspell", "Rosie Cotton of South Lane"));
    }

    @Test(timeOut = 120000)
    public void removalWaitsForWhatMatters() {
        setUp(GALADRIEL, "Savannah", 2, "Swords to Plowshares");
        addCard("Serra Angel", opp);
        addCard("Watchwolf", opp);
        ai.setLife(40, null);
        assertCast(runTurn(), "Swords to Plowshares", true); // five mana
        setUp(GALADRIEL, "Savannah", 2, "Swords to Plowshares");
        addCard("Watchwolf", opp);
        ai.setLife(40, null);
        assertCast(runTurn(), "Swords to Plowshares", false);
    }

    private static void assertCast(final List<String> cast, final String name, final boolean expected) {
        AssertJUnit.assertEquals(name + ": " + cast, expected, cast.contains(name));
    }

    @Test
    public void pactOfNegationWaitsForWhatMatters() {
        setUp(GALADRIEL, "Savannah", 4);
        AssertJUnit.assertFalse(counters("Pact of Negation", "Bastion of Remembrance", null));
    }

    @Test
    public void pactOfNegationStopsTheLastPieceOfACombo() {
        setUp(GALADRIEL, "Savannah", 4);
        addCard("Scurry Oak", opp);
        AssertJUnit.assertTrue(counters("Pact of Negation", "Rosie Cotton of South Lane", null));
    }

    @Test
    public void pactOfNegationStopsABigReanimation() {
        setUp(GALADRIEL, "Savannah", 4);
        AssertJUnit.assertTrue(counters("Pact of Negation", "Reanimate", addCardToZone("Griselbrand", opp, ZoneType.Graveyard)));
    }

    @Test
    public void aCounterspellThatCostsManaStopsATutorToo() {
        setUp(GALADRIEL, "Savannah", 4);
        AssertJUnit.assertTrue(counters("Counterspell", "Demonic Tutor", null));
    }

    @Test(timeOut = 120000)
    public void theFetchedLandCastsTheHand() {
        setUp(GALADRIEL, "Forest", 0, "Avacyn's Pilgrim", "Mana Drain", "Misty Rainforest");
        final List<Card> lands = List.of(addCardToZone("Tundra", ai, ZoneType.Library), addCardToZone("Tropical Island", ai, ZoneType.Library));
        AssertJUnit.assertEquals("green for the Pilgrim", "Tropical Island", LandPick.forHand(ai, lands).getName());
        addCard("Savannah", ai);
        AssertJUnit.assertNotNull(LandPick.forHand(ai, List.of(lands.get(0), addCardToZone("Forest", ai, ZoneType.Library))));
    }

    @Test(timeOut = 120000)
    public void creaturesHelpToPayForChordOfCalling() {
        // six mana for Scurry Oak, with four lands and two creatures that make none
        setUp(GALADRIEL, "Savannah", 4, "Chord of Calling");
        pieces();
        addCard("Rosie Cotton of South Lane", ai);
        addCard("Reclamation Sage", ai);
        addCard("Shrieking Drake", ai);
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("the combo is complete: " + cast, inPlay("Scurry Oak") || inPlay("Basking Broodscale"));
    }

    @Test(timeOut = 120000)
    public void theOakBeforeTheTutorForRosie() {
        // turn 3 of a recorded game, in which Voice of Victory was cast
        setUp(GALADRIEL, "Savannah", 3, "Scurry Oak", "Voice of Victory", "Neoform");
        pieces();
        addCard("Thrasios, Triton Hero", ai);
        final List<String> cast = runTurn();
        AssertJUnit.assertEquals("" + cast, "Scurry Oak", cast.isEmpty() ? null : cast.get(0));
    }

    @Test(timeOut = 120000)
    public void theFirstPieceIsSearchedForToo() {
        // turn 5 of a recorded game: five mana, no piece yet, and nothing was cast
        setUp(GALADRIEL, "Savannah", 5, "Green Sun's Zenith", "Force of Will");
        addCard(GALADRIEL, ai);
        pieces();
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("" + cast, cast.contains("Green Sun's Zenith"));
    }

    @Test(timeOut = 120000)
    public void archdruidsCharmIsATutor() {
        // it stayed in the hand from turn 3 to turn 8
        setUp(GALADRIEL, "Forest", 6, "Archdruid's Charm");
        addCard(GALADRIEL, ai);
        pieces();
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("" + cast, cast.contains("Archdruid's Charm"));
        AssertJUnit.assertTrue("a piece: " + ai.getCardsIn(ZoneType.Hand) + ai.getCreaturesInPlay(), ai.getCardsIn(ZoneType.Library).size() < 44
                && List.of("Scurry Oak", "Basking Broodscale", "Rosie Cotton of South Lane", "Mighty Mutanimals").stream()
                .anyMatch(name -> inPlay(name) || !ai.getCardsIn(ZoneType.Hand, name).isEmpty()));
    }

    @Test(timeOut = 120000)
    public void twoTutorsForTwoPieces() {
        // Oak now, Rosie next turn
        setUp(GALADRIEL, "Savannah", 5, "Green Sun's Zenith", "Chord of Calling");
        pieces();
        addCard("Reclamation Sage", ai);
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("the first piece is there: " + cast, inPlay("Scurry Oak"));
    }

    // ------------------------------------------------------------------------------------------------ the opening hand

    private boolean keeps(final String commander, final int mulligans, final String... hand) {
        setUp(table(), commander, "Forest", 0, hand);
        for (int i = 0; i < mulligans; i++) {
            ai.getStats().notifyHasMulliganed();
        }
        for (final String land : new String[] {"Savannah", "Tropical Island", "Tundra", "Scrubland", "Underground Sea"}) {
            for (int i = 0; i < 8; i++) {
                addCardToZone(land, ai, ZoneType.Library);
            }
        }
        return OpeningHand.keep(ai, ai.getCardsIn(ZoneType.Hand), Math.max(0, mulligans - 1), false, null, 4);
    }

    @Test
    public void theFreeMulliganLooksForAWayToTheCombo() {
        final String[] noWay = {"Savannah", "Savannah", "Tropical Island", "Llanowar Elves", "Danny Pink", "Force of Will", "Swan Song"};
        AssertJUnit.assertFalse("no piece and no tutor", keeps(GALADRIEL, 0, noWay));
        AssertJUnit.assertTrue("but it is good enough once the free one is used", keeps(GALADRIEL, 1, noWay));
        AssertJUnit.assertTrue("a tutor", keeps(GALADRIEL, 0,
                "Savannah", "Savannah", "Tropical Island", "Llanowar Elves", "Danny Pink", "Force of Will", "Chord of Calling"));
        AssertJUnit.assertTrue("a creature that searches", keeps(GALADRIEL, 0,
                "Savannah", "Savannah", "Tropical Island", "Llanowar Elves", "Danny Pink", "Force of Will", "Recruiter of the Guard"));
        AssertJUnit.assertTrue("Fiend Hunter for Abdel", keeps("Abdel Adrian, Gorion's Ward", 0,
                "Tundra", "Tundra", "Tundra", "Fiend Hunter", "Force of Will", "Swan Song", "Counterspell"));
        AssertJUnit.assertFalse("one land", keeps(GALADRIEL, 1,
                "Savannah", "Danny Pink", "Scurry Oak", "Beast Whisperer", "Force of Will", "Swan Song", "Chord of Calling"));
    }

    // ------------------------------------------------------------------------------------------------ Sefris

    @Test(timeOut = 120000)
    public void griselbrandComesBackEarly() {
        // the hand of a real game, in which Animate Dead was held for five turns
        setUp(table(), SEFRIS, "Caves of Koilos", 1, "Ghostly Pilferer", "Animate Dead", "Malakir Rebirth", "Necromancy", "Island");
        addCard("Sea of Clouds", ai);
        for (final Player p : ai.getOpponents()) {
            addCards("Forest", 2, p);
            addCard("Llanowar Elves", p);
        }
        addCardToZone("Griselbrand", ai, ZoneType.Graveyard);
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("Griselbrand is back: " + cast, inPlay("Griselbrand"));
    }

    @Test(timeOut = 120000)
    public void theBigCreatureIsDiscardedFirst() {
        // turn 5 of a recorded game, in which Necromancy took a Gravecrawler
        setUp(SEFRIS, "Swamp", 5, "Malakir Rebirth", "Necromancy", "Griselbrand", "Victimize");
        addCard("Ghostly Pilferer", ai);
        addCardToZone("Gravecrawler", opp, ZoneType.Graveyard);
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("Griselbrand is back: " + cast, inPlay("Griselbrand"));
    }

    @Test(timeOut = 120000)
    public void victimizeReturnsTwo() {
        setUp(SEFRIS, "Underground Sea", 3, "Victimize");
        addCard("Ghostly Pilferer", ai);
        addCardToZone("Griselbrand", ai, ZoneType.Graveyard);
        addCardToZone("Archon of Cruelty", ai, ZoneType.Graveyard);
        final List<String> cast = runTurn();
        AssertJUnit.assertTrue("both are back: " + cast, inPlay("Griselbrand") && inPlay("Archon of Cruelty"));
    }

    private int reanimatorTerm(final String commander, final boolean inPlay) {
        setUp(commander, "Underground Sea", 2, "Animate Dead");
        for (final String name : new String[] {"Reanimate", "Necromancy", "Dance of the Dead", "Entomb", "Frantic Search",
                "Archon of Cruelty", "Ashen Rider", "Sun Titan", "Toxrill, the Corrosive"}) {
            addCardToZone(name, ai, ZoneType.Library);
        }
        if (!inPlay) {
            addCardToZone("Griselbrand", ai, ZoneType.Graveyard);
        }
        return DeckPlan.forSetting("auto", ai).combos.term(ai);
    }

    /** What the big creature in the graveyard is worth while the spell waits in the hand. */
    @Test
    public void waitingIsWorthLessWithAPlan() {
        final int without = reanimatorTerm("Isamaru, Hound of Konda", false) - reanimatorTerm("Isamaru, Hound of Konda", true);
        final int with = reanimatorTerm(SEFRIS, false) - reanimatorTerm(SEFRIS, true);
        AssertJUnit.assertTrue("with a plan " + with + ", without " + without, with > 0 && with * 2 < without);
    }

    // ------------------------------------------------------------------------------------------------ the files

    @Test
    public void aDeckWithoutAPlanIsLeftAlone() {
        setUp("Isamaru, Hound of Konda", "Underground Sea", 2, "Animate Dead", "Ghostly Pilferer");
        addCardToZone("Griselbrand", ai, ZoneType.Graveyard);
        final List<SpellAbility> offered = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            offered.addAll(c.getSpellAbilities());
        }
        final List<SpellAbility> approved = new ArrayList<>();
        final List<SpellAbility> extras = new ArrayList<>();
        final FlatMonteCarloPicker.Config cfg = new FlatMonteCarloPicker.Config();
        PlayPoints.apply(ai, offered, approved, extras, cfg, sa -> true);
        AssertJUnit.assertTrue(approved.isEmpty() && extras.isEmpty() && cfg.points.isEmpty());
        AssertJUnit.assertEquals(3, cfg.extraCandidates);
        AssertJUnit.assertTrue("waiting with the spell is worth what it was", StrategicEvaluator.adjust(ai, cfg) > 300);
    }

    @Test
    public void everyPlanCanBeReadAndNamesRealCards() {
        final java.io.File[] files = new java.io.File(ForgeConstants.AI_PLANS_DIR).listFiles();
        AssertJUnit.assertTrue("plans in " + ForgeConstants.AI_PLANS_DIR, files != null && files.length >= 2);
        final Set<String> cards = CardScriptNames.names();
        final List<String> problems = new ArrayList<>();
        for (final java.io.File file : files) {
            for (final String name : PlayPoints.parse(FileUtil.readFile(file), problems).names) {
                if (!cards.contains(name)) {
                    problems.add(file.getName() + ": no card named '" + name + "'");
                }
            }
        }
        AssertJUnit.assertTrue(String.join("\n", problems), problems.isEmpty());
    }

    @Test
    public void aHandFullOfPiecesKeepsTheOnesForTheCombo() {
        // turn 8 of a recorded game: more to discard than there were other cards, and all seven drains went
        setUp("Teysa Karlov", "Swamp", 6, "Toxic Deluge", "Damn", "Deadly Dispute", "Blood Artist", "Zulaport Cutthroat", "Cruel Celebrant",
                "Bastion of Remembrance", "Elas il-Kor, Sadistic Pilgrim", "Marionette Apprentice", "Gravecrawler", "Phyrexian Altar", "Viscera Seer");
        addCard("Pitiless Plunderer", ai);
        addCard("Carrion Feeder", ai);
        final CardCollection left = new CardCollection(ai.getCardsIn(ZoneType.Hand));
        final CardCollection discarded = ((PlayerControllerAi) ai.getController()).getAi().getCardsToDiscard(9, null, null);
        AssertJUnit.assertEquals("" + discarded, 9, discarded.size());
        left.removeAll(discarded);
        AssertJUnit.assertTrue("a drain: " + left, left.anyMatch(c -> Set.of("Blood Artist", "Zulaport Cutthroat", "Cruel Celebrant",
                "Bastion of Remembrance", "Elas il-Kor, Sadistic Pilgrim", "Marionette Apprentice").contains(c.getName())));
    }

    @Test
    public void noBlinkThatDrawsTheLastCards() {
        // turn 7 of a recorded game: endless mana, and Emiel drew the whole library through The Great Henge
        setUp(GALADRIEL, "Savannah", 8);
        final Card emiel = addCard("Emiel the Blessed", ai);
        addCard("The Great Henge", ai);
        addCard("Elvish Mystic", ai);
        addCardToZone("Scurry Oak", ai, ZoneType.Library);
        addCardToZone("Rosie Cotton of South Lane", ai, ZoneType.Library);
        game.getAction().checkStateEffects(true);
        SpellAbility blink = null;
        for (final SpellAbility sa : emiel.getSpellAbilities()) {
            blink = sa.isActivatedAbility() ? sa : blink;
        }
        AssertJUnit.assertFalse("with a library", CatalogPlan.held(ai, blink));
        while (ai.getCardsIn(ZoneType.Library).size() > 10) {
            ai.getZone(ZoneType.Library).remove(ai.getCardsIn(ZoneType.Library).get(0));
        }
        AssertJUnit.assertTrue("with ten cards left", CatalogPlan.held(ai, blink));
    }
}
