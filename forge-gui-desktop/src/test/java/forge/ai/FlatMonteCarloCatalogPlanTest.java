package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.ReturnerLoopPlan;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.cost.Cost;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** The build and aim lines of ai-combos.txt: pieces are searched for and cast, and the triggers go to the right card. */
public class FlatMonteCarloCatalogPlanTest extends AITest {
    private Game game;
    private Player ai;
    private Player opp;

    private void setUp(final String land, final int lands, final String... hand) {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (int i = 0; i < 40; i++) {
            addCardToZone("Plains", ai, ZoneType.Library);
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        addCards(land, lands, ai);
        for (final String name : hand) {
            addCardToZone(name, ai, ZoneType.Hand);
        }
    }

    private void library(final String... names) {
        for (final String name : names) {
            addCardToZone(name, ai, ZoneType.Library);
        }
    }

    private int tokens() {
        int result = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            result += c.isToken() ? 1 : 0;
        }
        return result;
    }

    private String log() {
        final java.util.List<forge.game.GameLogEntry> log = game.getGameLog().getAllEntries();
        return "\n" + log.subList(0, Math.min(log.size(), 40));
    }

    /** Plays the AI's turn. */
    private void runTurn() {
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        for (int i = 0; i < 4000 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
    }

    private void assertLooped() {
        runTurn();
        AssertJUnit.assertFalse("no draw" + log(), game.isGameOver());
        AssertJUnit.assertTrue("enough to kill: " + tokens() + log(), tokens() >= opp.getLife() + 10);
        AssertJUnit.assertTrue("not without end: " + tokens(), tokens() < 100);
    }

    @Test(timeOut = 120000)
    public void oakThenRosie() {
        setUp("Savannah", 6, "Rosie Cotton of South Lane", "Scurry Oak");
        addCard("Birds of Paradise", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theLoopIsNotCutShort() {
        setUp("Savannah", 6, "Rosie Cotton of South Lane", "Scurry Oak");
        opp.setLife(90, null);
        runTurn();
        AssertJUnit.assertTrue("a hundred rounds: " + tokens() + log(), tokens() >= 100);
    }

    @Test(timeOut = 120000)
    public void mutanimalsStartsWithTheBroodscaleInPlay() {
        setUp("Savannah", 4, "Mighty Mutanimals");
        addCard("Basking Broodscale", ai);
        addCard("Llanowar Elves", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void aPieceIsCastBeforeTheOtherCanBePaid() {
        setUp("Savannah", 3, "Rosie Cotton of South Lane", "Scurry Oak");
        runTurn();
        AssertJUnit.assertTrue("the Oak is in play" + log(), ai.isCardInPlay("Scurry Oak"));
    }

    @Test(timeOut = 120000)
    public void neoformTakesRosie() {
        setUp("Savannah", 1, "Neoform");
        addCard("Island", ai);
        addCard("Scurry Oak", ai);
        addCard("Llanowar Elves", ai);
        addCard("Bloom Tender", ai);
        library("Rosie Cotton of South Lane", "Glen Elendra Guardian", "Beast Whisperer");
        assertLooped();
        AssertJUnit.assertTrue("the elves are not what is needed", ai.isCardInPlay("Llanowar Elves"));
    }

    @Test(timeOut = 120000)
    public void evolutionChordAndZenith() {
        for (final String tutor : new String[] {"Eldritch Evolution", "Chord of Calling", "Green Sun's Zenith", "Finale of Devastation"}) {
            final boolean oak = !tutor.equals("Eldritch Evolution");
            setUp("Savannah", 6, tutor);
            addCard("Llanowar Elves", ai);
            addCard(oak ? "Mighty Mutanimals" : "Scurry Oak", ai);
            library("Rosie Cotton of South Lane", "Scurry Oak", "Glen Elendra Guardian");
            runTurn();
            AssertJUnit.assertTrue(tutor + log(), ai.isCardInPlay("Scurry Oak")
                    && (ai.isCardInPlay("Rosie Cotton of South Lane") || ai.isCardInPlay("Mighty Mutanimals")));
            AssertJUnit.assertTrue(tutor + ": " + tokens() + log(), tokens() >= 30);
        }
    }

    @Test(timeOut = 120000)
    public void recruiterFetchesAPieceAndItIsCast() {
        setUp("Savannah", 6, "Recruiter of the Guard");
        addCard("Scurry Oak", ai);
        library("Rosie Cotton of South Lane", "Glen Elendra Guardian", "Birds of Paradise");
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void aTutorIsNotSpentOnSomethingElse() {
        setUp("Savannah", 3, "Nature's Rhythm");
        library("Rosie Cotton of South Lane", "Scurry Oak", "Llanowar Elves");
        runTurn();
        AssertJUnit.assertFalse("no Elves" + log(), ai.isCardInPlay("Llanowar Elves"));
    }

    /** The drain has to go round until the opponent is dead. */
    private void assertDrained() {
        runTurn();
        AssertJUnit.assertTrue("the opponent is at " + opp.getLife() + log(), opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void skeletonPlundererAndEachAltar() {
        for (final String altar : new String[] {"Phyrexian Altar", "Ashnod's Altar", "Warren Soultrader"}) {
            setUp("Swamp", 2, "Reassembling Skeleton");
            addCard("Pitiless Plunderer", ai);
            addCard("Zulaport Cutthroat", ai);
            addCard(altar, ai);
            assertDrained();
        }
    }

    @Test(timeOut = 120000)
    public void teysaMakesEveryOutletGoRound() {
        for (final String outlet : new String[] {"Viscera Seer", "Carrion Feeder", "Woe Strider", "Yawgmoth, Thran Physician"}) {
            setUp("Swamp", 2);
            addCard("Teysa Karlov", ai);
            addCard("Pitiless Plunderer", ai);
            addCard("Elas il-Kor, Sadistic Pilgrim", ai);
            addCard(outlet, ai);
            addCardToZone("Reassembling Skeleton", ai, ZoneType.Graveyard);
            assertDrained();
        }
    }

    @Test(timeOut = 120000)
    public void withoutTeysaTheSeerDoesNotGoRound() {
        setUp("Swamp", 2, "Reassembling Skeleton");
        addCard("Pitiless Plunderer", ai);
        addCard("Zulaport Cutthroat", ai);
        addCard("Viscera Seer", ai);
        runTurn();
        AssertJUnit.assertTrue("one Treasure a round is not enough" + log(), opp.getLife() > 10);
    }

    @Test(timeOut = 120000)
    public void gravecrawlerNeedsAZombie() {
        setUp("Swamp", 1, "Gravecrawler");
        addCard("Phyrexian Altar", ai);
        addCard("Bastion of Remembrance", ai);
        addCard("Midnight Reaper", ai);
        assertDrained();
    }

    @Test(timeOut = 120000)
    public void diabolicIntentFetchesTheMissingDrain() {
        setUp("Swamp", 5, "Diabolic Intent", "Gravecrawler");
        addCard("Warren Soultrader", ai);
        addCard("Doomed Traveler", ai);
        library("Zulaport Cutthroat", "Griselbrand", "Grave Pact");
        assertDrained();
    }

    private void assertMilled() {
        runTurn();
        AssertJUnit.assertTrue("the library is empty: " + opp.getCardsIn(ZoneType.Library).size() + log(),
                game.isGameOver() || opp.getCardsIn(ZoneType.Library).isEmpty());
    }

    @Test(timeOut = 120000)
    public void guideAndHospitallerMillEverything() {
        setUp("Plains", 5, "Karmic Guide");
        addCard("Altar of Dementia", ai);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        addCardToZone("Griselbrand", ai, ZoneType.Graveyard);
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void everyReanimationSpellStartsIt() {
        for (final String spell : new String[] {"Reanimate", "Animate Dead", "Necromancy"}) {
            setUp("Swamp", 3, spell);
            addCard("Altar of Dementia", ai);
            addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
            addCardToZone("Metamorphosis Fanatic", ai, ZoneType.Graveyard);
            addCardToZone("Archon of Cruelty", ai, ZoneType.Graveyard);
            assertMilled();
        }
    }

    @Test(timeOut = 120000)
    public void soultraderAndKonradDrain() {
        setUp("Swamp", 1, "Reanimate");
        addCard("Warren Soultrader", ai);
        addCard("Syr Konrad, the Grim", ai);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        assertDrained();
    }

    @Test(timeOut = 120000)
    public void theTreasureLoopEnds() {
        setUp("Swamp", 1, "Reanimate");
        addCard("Warren Soultrader", ai);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        addCardToZone("Archon of Cruelty", ai, ZoneType.Graveyard);
        runTurn();
        AssertJUnit.assertTrue("Treasures" + log(), ai.getCardsIn(ZoneType.Battlefield).stream()
                .filter(c -> c.getName().equals("Treasure Token")).count() >= 10);
        AssertJUnit.assertTrue("and the last trigger takes the Archon" + log(), ai.isCardInPlay("Archon of Cruelty"));
    }

    @Test(timeOut = 120000)
    public void buriedAliveTakesTheReturners() {
        setUp("Swamp", 4, "Buried Alive", "Reanimate");
        addCard("Altar of Dementia", ai);
        library("Archon of Cruelty", "Griselbrand", "Sun Titan", "Karmic Guide", "Sister Hospitaller");
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void theAltarFromTheHandAndTheGuideInPlay() {
        // turn 7 of a recorded game: eight lands, and the AI cast something else
        setUp("Scrubland", 8, "Altar of Dementia", "Sister Hospitaller", "Hashaton, Scarab's Fist");
        addCard("Karmic Guide", ai);
        addCard("Griselbrand", ai);
        addCardToZone("Dusk Mangler", ai, ZoneType.Graveyard);
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void theAltarFirstThenTheGuide() {
        setUp("Scrubland", 7, "Altar of Dementia", "Karmic Guide");
        addCardToZone("Metamorphosis Fanatic", ai, ZoneType.Graveyard);
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void giftsForExactlyTwo() {
        setUp("Underground Sea", 5, "Gifts Ungiven", "Reanimate");
        addCard("Altar of Dementia", ai);
        library("Archon of Cruelty", "Griselbrand", "Sun Titan", "Karmic Guide", "Sister Hospitaller", "Demonic Tutor");
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void giftsWithTheGuideInTheHand() {
        setUp("Underground Sea", 4, "Gifts Ungiven", "Karmic Guide", "Altar of Dementia");
        library("Archon of Cruelty", "Griselbrand", "Sun Titan", "Metamorphosis Fanatic", "Sister Hospitaller", "Demonic Tutor");
        runTurn();
        AssertJUnit.assertTrue("a returner is in the graveyard" + log(), ai.getCardsIn(ZoneType.Graveyard).stream()
                .anyMatch(c -> c.getName().equals("Sister Hospitaller") || c.getName().equals("Metamorphosis Fanatic")));
        AssertJUnit.assertTrue("the Guide is kept", ai.getCardsIn(ZoneType.Hand).stream().anyMatch(c -> c.getName().equals("Karmic Guide")));
    }

    @Test(timeOut = 120000)
    public void theSpawnPayForTheOak() {
        setUp("Savannah", 6, "Mighty Mutanimals", "Green Sun's Zenith");
        addCard("Basking Broodscale", ai);
        library("Scurry Oak", "Beast Whisperer", "Thrasios, Triton Hero");
        runTurn();
        AssertJUnit.assertTrue("the Oak makes Squirrels too: " + tokens() + log(), ai.isCardInPlay("Scurry Oak") && tokens() >= 45);
    }

    @Test(timeOut = 120000)
    public void chordFindsTheOakDuringTheManaLoop() {
        // turn 4 of a recorded game, in which Chord of Calling came after the loop, and nothing started it again
        setUp("Savannah", 6, "Rosie Cotton of South Lane", "Chord of Calling");
        addCard("Basking Broodscale", ai);
        library("Scurry Oak", "Beast Whisperer");
        runTurn();
        final long squirrels = ai.getCreaturesInPlay().stream().filter(c -> c.getName().startsWith("Squirrel")).count();
        AssertJUnit.assertTrue("Squirrels: " + squirrels + log(), squirrels >= opp.getLife());
    }

    @Test(timeOut = 120000)
    public void theManaOfTheLoopDigsForTheWin() {
        // turn 7 of a recorded game: the loop had stopped at 40 mana, for ten cards from Thrasios
        setUp("Savannah", 5, "Rosie Cotton of South Lane");
        addCard("Tropical Island", ai);
        addCard("Basking Broodscale", ai);
        addCard("Thrasios, Triton Hero", ai);
        for (int i = 0; i < 60; i++) {
            addCardToZone("Llanowar Elves", ai, ZoneType.Library);
        }
        final Card finale = addCardToZone("Finale of Devastation", ai, ZoneType.Library);
        ai.getZone(ZoneType.Library).remove(finale);
        ai.getZone(ZoneType.Library).add(finale, 14);
        runTurn();
        AssertJUnit.assertTrue("the opponent is at " + opp.getLife() + ", hand " + ai.getCardsIn(ZoneType.Hand) + " tokens " + tokens(), opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void theBroodscaleAdaptsToStart() {
        // turn 8 of a recorded game: Rosie Cotton was there first, and nothing gave the first counter
        setUp("Savannah", 8, "Basking Broodscale", "Emiel the Blessed");
        addCard("Rosie Cotton of South Lane", ai);
        runTurn();
        AssertJUnit.assertTrue("Spawn: " + tokens() + log(), tokens() >= 30);
    }

    @Test(timeOut = 120000)
    public void aBiggerCreatureMakesTheOakEvolve() {
        setUp("Savannah", 3, "Reclamation Sage");
        addCard("Scurry Oak", ai);
        addCard("Rosie Cotton of South Lane", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void zenithFindsACreatureThatMakesTheOakEvolve() {
        setUp("Savannah", 3, "Green Sun's Zenith");
        addCard("Scurry Oak", ai);
        addCard("Rosie Cotton of South Lane", ai);
        library("Fyndhorn Elves", "Reclamation Sage", "Bloom Tender", "Badgermole Cub");
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void konradComesBeforeTheTreasureLoop() {
        setUp("Swamp", 6, "Reanimate", "Syr Konrad, the Grim");
        addCard("Warren Soultrader", ai);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        assertDrained();
    }

    @Test(timeOut = 120000)
    public void bothReturnersInPlayAreSacrificedFirst() {
        // turn 8 of a recorded game, which went on for another turn
        setUp("Swamp", 3, "Necromancy");
        addCard("Warren Soultrader", ai);
        addCard("Syr Konrad, the Grim", ai);
        addCard("Sister Hospitaller", ai);
        addCard("Metamorphosis Fanatic", ai);
        assertDrained();
    }

    @Test(timeOut = 120000)
    public void theWholeBoardIsSacrificedForTheKill() {
        // turn 10 of a recorded game: ten creatures and three drains, and the AI passed
        setUp("Swamp", 1);
        addCard("Carrion Feeder", ai);
        addCard("Zulaport Cutthroat", ai);
        addCard("Teysa Karlov", ai);
        addCards("Runeclaw Bear", 5, ai);
        opp.setLife(10, null);
        assertDrained();
    }

    @Test(timeOut = 120000)
    public void theDrainThatKillsIsSearchedFor() {
        setUp("Swamp", 4, "Demonic Tutor");
        addCard("Viscera Seer", ai);
        addCard("Teysa Karlov", ai);
        addCards("Runeclaw Bear", 5, ai);
        opp.setLife(10, null);
        library("Zulaport Cutthroat", "Liliana, Dreadhorde General");
        assertDrained();
    }

    @Test(timeOut = 20000)
    public void twoArmiesDoNotStopTheGame() {
        // turn 27 of two recorded games: one attack was weighed for half an hour
        setUp("Savannah", 1);
        addCards("Runeclaw Bear", 400, ai);
        addCards("Runeclaw Bear", 300, opp);
        AssertJUnit.assertTrue(ComputerUtil.evaluateBoardPosition(ai, opp) > 0);
    }

    @Test(timeOut = 20000)
    public void aRemovalTargetIsFoundInAnArmy() {
        // two more games stood still here: a whole combat was weighed for each possible target
        setUp("Savannah", 1);
        addCards("Runeclaw Bear", 22, ai);
        addCards("Runeclaw Bear", 100, opp);
        addCards("Serra Angel", 5, opp);
        AssertJUnit.assertEquals("Serra Angel", ComputerUtilCard.getBestRemovalTargetAI(ai, opp.getCreaturesInPlay()).getName());
    }

    @Test(timeOut = 120000)
    public void finaleWinsOnTheSpot() {
        setUp("Savannah", 6, "Rosie Cotton of South Lane", "Finale of Devastation");
        addCard("Basking Broodscale", ai);
        library("Reclamation Sage");
        runTurn();
        AssertJUnit.assertTrue("the opponent is at " + opp.getLife() + log(), opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void crossroadsWinsOnTheSpot() {
        setUp("Savannah", 7, "Rosie Cotton of South Lane", "Concordant Crossroads", "Scurry Oak");
        runTurn();
        AssertJUnit.assertTrue("the opponent is at " + opp.getLife() + log(), opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void aLonePieceStaysHome() {
        setUp("Savannah", 3);
        final Card oak = addCard("Scurry Oak", ai);
        oak.addCounterInternal(forge.game.card.CounterEnumType.P1P1, 4, ai, false, null, null);
        oak.setSickness(false);
        library("Rosie Cotton of South Lane");
        runTurn();
        AssertJUnit.assertEquals("no attack with the Oak" + log(), 20, opp.getLife());
    }

    @Test(timeOut = 120000)
    public void dannyPinkDoesNotEmptyTheLibrary() {
        for (int round = 0; round < 3; round++) { // the modes are shuffled
            setUp("Savannah", 3, "Reclamation Sage");
            addCard("Danny Pink", ai);
            addCard("Galadriel, Light of Valinor", ai);
            addTokens("g_1_1_squirrel", 45, ai);
            for (int i = 0; i < 12; i++) {
                library("Plains");
            }
            opp.setLife(500, null);
            runTurn();
            AssertJUnit.assertTrue("cards are left: " + ai.getCardsIn(ZoneType.Library).size() + log(),
                    ai.getCardsIn(ZoneType.Library).size() > 20);
        }
    }

    @Test(timeOut = 120000)
    public void galadrielTurnsTheSpawnIntoAnArmy() {
        // turn 4 of a recorded game: the loop had run on turn 3, and it took until turn 6 to kill three opponents
        for (final String second : new String[] {"Mighty Mutanimals", "Rosie Cotton of South Lane"}) {
            setUp("Savannah", 2, "Arbor Elf");
            addCard("Tropical Island", ai);
            addCard("Tundra", ai);
            ai.addCommander(addCardToZone("Galadriel, Light of Valinor", ai, ZoneType.Command));
            addCard("Basking Broodscale", ai).addCounterInternal(CounterEnumType.P1P1, 1, ai, false, null, null);
            addCard(second, ai);
            addTokens("c_0_1_eldrazi_spawn_sac", 60, ai);
            ai.getCreaturesInPlay().forEach(c -> c.setSickness(false));
            opp.setLife(45, null);
            runTurn();
            AssertJUnit.assertTrue(second + ": " + opp.getLife() + log(), opp.getLife() <= 0);
        }
    }

    @Test(timeOut = 120000)
    public void dannyPinkStaysInTheHandWithAnArmy() {
        // lost in a recorded game: each of 60 Squirrels drew a card for the counter that it got
        setUp("Tropical Island", 5, "Danny Pink");
        ai.addCommander(addCard("Galadriel, Light of Valinor", ai));
        addTokens("g_1_1_squirrel", 45, ai);
        opp.setLife(500, null);
        runTurn();
        AssertJUnit.assertFalse("not cast" + log(), ai.isCardInPlay("Danny Pink"));
    }

    @Test(timeOut = 120000)
    public void crossroadsWaitsForTheArmy() {
        setUp("Tropical Island", 3, "Concordant Crossroads", "Llanowar Elves");
        ai.addCommander(addCard("Galadriel, Light of Valinor", ai));
        library("Rosie Cotton of South Lane", "Scurry Oak");
        runTurn();
        AssertJUnit.assertFalse("kept" + log(), ai.isCardInPlay("Concordant Crossroads"));
    }

    @Test(timeOut = 120000)
    public void lifeIsPaidForTheLandThatMakesTheCombo() {
        // from a recorded game: the land came in tapped with Mighty Mutanimals in the hand and the Oak in play
        setUp("Savannah", 2, "Temple Garden", "Mighty Mutanimals");
        ai.addCommander(addCard("Galadriel, Light of Valinor", ai));
        addCard("Scurry Oak", ai).setSickness(false);
        addCard("Elvish Mystic", ai).setSickness(false);
        ai.setLife(19, null);
        for (int i = 0; i < 2; i++) {
            addCard("Serra Angel", opp);
        }
        runTurn();
        AssertJUnit.assertTrue("cast" + log(), ai.isCardInPlay("Mighty Mutanimals"));
    }

    /** Sefris with Griselbrand and three cards in hand. */
    private void griselbrand(final int life) {
        setUp("Swamp", 3, "Archon of Cruelty", "Ashen Rider", "Jin-Gitaxias, Progress Tyrant");
        ai.addCommander(addCard("Sefris of the Hidden Ways", ai));
        addCard("Griselbrand", ai).setSickness(false);
        ai.setLife(life, null);
        for (int i = 0; i < 60; i++) {
            addCardToZone("Ashen Rider", ai, ZoneType.Library);
        }
    }

    @Test(timeOut = 120000)
    public void griselbrandDrawsWithAFullHand() {
        // in a recorded game he was in play from turn 2 to 10 with up to 88 life, and never used: the hand would have been too big
        griselbrand(39);
        runTurn();
        AssertJUnit.assertTrue("life for cards" + log(), ai.getCardsIn(ZoneType.Library).size() < 100 - 14);
        AssertJUnit.assertTrue("but not all of it: " + ai.getLife(), ai.getLife() >= 8);
    }

    @Test(timeOut = 120000)
    public void griselbrandStopsInTime() {
        griselbrand(14);
        for (final Card c : ai.getCreaturesInPlay()) {
            c.setSickness(true); // or he attacks first, and the seven life are there
        }
        runTurn();
        AssertJUnit.assertTrue("14 life are too few" + log(), ai.getCardsIn(ZoneType.Library).size() > 100 - 7);
    }

    private void sefris(final int lands, final String... hand) {
        setUp("Swamp", lands, hand);
        ai.addCommander(addCardToZone("Sefris of the Hidden Ways", ai, ZoneType.Command));
        ai.setLife(40, null);
        library("Griselbrand", "Entomb", "Reanimate", "Altar of Dementia", "Karmic Guide", "Sister Hospitaller", "Jin-Gitaxias, Progress Tyrant");
    }

    @Test(timeOut = 120000)
    public void entombAndReanimateBringGriselbrand() {
        sefris(2, "Entomb", "Reanimate", "Altar of Dementia");
        runTurn();
        AssertJUnit.assertTrue("on turn 2" + log(), ai.isCardInPlay("Griselbrand"));
        AssertJUnit.assertTrue("and cards for life: " + ai.getLife(), ai.getLife() < 32);
    }

    @Test(timeOut = 120000)
    public void theFrogDiscardsGriselbrandForReanimate() {
        // an Opus game: turn 3, with another big creature in the graveyard already
        sefris(1, "Reanimate", "Griselbrand", "Ashen Rider", "Altar of Dementia");
        addCard("Psychic Frog", ai);
        addCardToZone("Archon of Cruelty", ai, ZoneType.Graveyard);
        runTurn();
        AssertJUnit.assertTrue("Griselbrand" + log(), ai.isCardInPlay("Griselbrand"));
    }

    @Test(timeOut = 120000)
    public void nothingIsCastWhenTheOpponentsHaveNoCardsLeft() {
        // a recorded game: all libraries were empty, and Sefris went on until her own was empty too
        sefris(6, "Psychic Frog", "Warren Soultrader", "Altar of Dementia");
        opp.getZone(ZoneType.Library).removeAllCards(true);
        runTurn();
        AssertJUnit.assertEquals("the hand stays" + log(), 3, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test(timeOut = 120000)
    public void theTutorFindsTheMissingHalf() {
        sefris(4, "Demonic Tutor", "Reanimate"); // in a recorded game it took Altar of Dementia on turn 4
        runTurn();
        AssertJUnit.assertTrue("Entomb was found" + log(), ai.isCardInPlay("Griselbrand"));
        sefris(4, "Demonic Tutor", "Entomb");
        runTurn();
        AssertJUnit.assertTrue("Reanimate was found" + log(), ai.isCardInPlay("Griselbrand"));
    }

    @Test(timeOut = 120000)
    public void arborElfUntapsForMore() {
        setUp("Forest", 2, "Llanowar Elves", "Elvish Mystic", "Fyndhorn Elves");
        ai.addCommander(addCardToZone("Galadriel, Light of Valinor", ai, ZoneType.Command));
        addCard("Arbor Elf", ai).setSickness(false);
        runTurn();
        AssertJUnit.assertEquals("three mana from two Forests" + log(), 0,
                ai.getCardsIn(ZoneType.Hand).stream().filter(c -> c.getName().contains("El")).count());
    }

    @Test(timeOut = 120000)
    public void theMeathookMassacreIsADrain() {
        setUp("Swamp", 2, "The Meathook Massacre");
        ai.addCommander(addCard("Teysa Karlov", ai));
        for (final String name : new String[] {"Pitiless Plunderer", "Reassembling Skeleton", "Viscera Seer"}) {
            addCard(name, ai).setSickness(false);
        }
        runTurn();
        AssertJUnit.assertTrue("in play" + log(), ai.isCardInPlay("The Meathook Massacre"));
        AssertJUnit.assertTrue("X is 0" + log(), ai.isCardInPlay("Teysa Karlov"));
        AssertJUnit.assertTrue("the opponent is at " + opp.getLife() + log(), opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void spareCreaturesBecomeCards() {
        // turns 11 to 14 of a recorded game: Yawgmoth and tokens in play, and nothing in the hand
        for (final String engine : new String[] {"Yawgmoth, Thran Physician", "Priest of Forgotten Gods", "Skullclamp"}) {
            setUp("Swamp", 2);
            ai.addCommander(addCard("Teysa Karlov", ai));
            addCard(engine, ai).setSickness(false);
            for (int i = 0; i < 3; i++) {
                addTokens("w_1_1_spirit_flying", 1, ai);
            }
            final int library = ai.getCardsIn(ZoneType.Library).size();
            runTurn();
            AssertJUnit.assertTrue(engine + " draws" + log(), ai.getCardsIn(ZoneType.Library).size() < library);
            AssertJUnit.assertTrue("Teysa stays", ai.isCardInPlay("Teysa Karlov"));
        }
    }

    private String discarded(final String... hand) {
        setUp("Savannah", 3, hand);
        library("Scurry Oak", "Sister Hospitaller", "Altar of Dementia");
        final forge.game.card.CardCollection cards = new forge.game.card.CardCollection(ai.getCardsIn(ZoneType.Hand));
        return ((PlayerControllerAi) ai.getController()).getAi().getCardsToDiscard(1, 1, cards, null).getFirst().getName();
    }

    @Test(timeOut = 120000)
    public void aPieceIsNotDiscardedUnlessItComesBack() {
        AssertJUnit.assertEquals("Rosie is kept", "Trained Armodon", discarded("Rosie Cotton of South Lane", "Trained Armodon"));
        AssertJUnit.assertEquals("the Guide is as good in the graveyard", "Karmic Guide", discarded("Karmic Guide", "Trained Armodon"));
    }

    /** A crowd against three creatures of the opponent, as in the recorded games. */
    private void crowd(final String token, final int tokens) {
        for (final Card c : addTokens(token, tokens, ai)) {
            c.setSickness(false);
        }
        addCards("Serra Angel", 3, opp);
    }

    @Test(timeOut = 120000)
    public void anArmyAttacksBeforeAnythingElse() {
        setUp("Savannah", 12, "Llanowar Elves", "Reclamation Sage", "Bloom Tender", "Badgermole Cub");
        addCard("Beast Whisperer", ai);
        addCard("The Great Henge", ai);
        addCard("Staff of Domination", ai);
        addCard("Concordant Crossroads", ai);
        addCard("Danny Pink", ai);
        crowd("g_1_1_squirrel", 60);
        runTurn();
        AssertJUnit.assertTrue("the opponent is at " + opp.getLife() + log(), opp.getLife() <= 0);
        for (final String name : new String[] {"Llanowar Elves", "Reclamation Sage", "Bloom Tender", "Badgermole Cub"}) {
            AssertJUnit.assertFalse(name + " is not cast first" + log(), ai.isCardInPlay(name));
        }
    }

    @Test(timeOut = 120000)
    public void theLastCardsAreNotDrawn() {
        setUp("Savannah", 9, "Llanowar Elves", "Elvish Mystic", "Fyndhorn Elves", "Arbor Elf");
        addCard("Beast Whisperer", ai);
        library("Rosie Cotton of South Lane", "Scurry Oak");
        while (ai.getCardsIn(ZoneType.Library).size() > 3) {
            ai.getZone(ZoneType.Library).remove(ai.getCardsIn(ZoneType.Library).getFirst());
        }
        runTurn();
        AssertJUnit.assertEquals("cards left" + log(), 3, ai.getCardsIn(ZoneType.Library).size());
    }

    @Test(timeOut = 120000)
    public void spawnStopAtEnoughMana() {
        setUp("Savannah", 3, "Rosie Cotton of South Lane");
        addCard("Basking Broodscale", ai);
        opp.setLife(100, null);
        runTurn();
        AssertJUnit.assertTrue("Spawn: " + tokens() + log(), tokens() >= 75 && tokens() <= 85);
    }

    @Test(timeOut = 120000)
    public void theSpawnAreSpent() {
        setUp("Savannah", 4, "Serra Angel", "Steel Hellkite");
        addCard("Thrasios, Triton Hero", ai);
        crowd("c_0_1_eldrazi_spawn_sac", 126);
        opp.setLife(100, null);
        library("Rosie Cotton of South Lane", "Scurry Oak");
        runTurn();
        AssertJUnit.assertTrue("both are cast" + log(), ai.isCardInPlay("Serra Angel") && ai.isCardInPlay("Steel Hellkite"));
        AssertJUnit.assertTrue("and Thrasios digs: " + ai.getCardsIn(ZoneType.Library).size() + log(), ai.getCardsIn(ZoneType.Library).size() < 38);
    }

    // ------------------------------------------------------------------------------------------------ a crowd attacks

    /** Three opponents without creatures, with a library each; the AI has 100 Squirrels that can attack. */
    private Player[] table() {
        final java.util.List<forge.game.player.RegisteredPlayer> players = new java.util.ArrayList<>();
        for (final String name : new String[] {"p2", "p1", "p3", "p4"}) {
            players.add(new forge.game.player.RegisteredPlayer(new forge.deck.Deck()).setPlayer(new LobbyPlayerAi(name, null)));
        }
        final forge.game.GameRules rules = new forge.game.GameRules(forge.game.GameType.Constructed);
        game = new forge.game.Game(players, rules, new forge.game.Match(rules, players, "Test"));
        game.setAge(forge.game.GameStage.Play);
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        for (final Player p : game.getPlayers()) {
            for (int i = 0; i < 20; i++) {
                addCardToZone("Plains", p, ZoneType.Library);
            }
        }
        for (final Card c : addTokens("g_1_1_squirrel", 100, ai)) {
            c.setSickness(false);
        }
        return new Player[] {opp, game.getPlayers().get(2), game.getPlayers().get(3)};
    }

    @Test(timeOut = 120000)
    public void theOpponentWithoutBlockersDies() {
        final Player[] opps = table();
        addTokens("w_1_1_soldier", 60, opps[0]);
        opps[0].setLife(40, null);
        opps[1].setLife(40, null);
        opps[2].setLife(200, null);
        runTurn();
        AssertJUnit.assertTrue("the one with 60 Soldiers lives" + log(), opps[0].getLife() > 0);
        AssertJUnit.assertTrue("the open one is at " + opps[1].getLife() + log(), opps[1].getLife() <= 0);
        AssertJUnit.assertTrue("enough stay at home: " + untapped(), untapped() >= 60 - ai.getLife() + 5);
    }

    @Test(timeOut = 120000)
    public void aBlockerWithLifelinkIsCounted() {
        // turn 28 of a recorded game: Griselbrand blocked, Sefris lived at 2, and 31 Soldiers had stayed at home
        final Player[] opps = table();
        addCard("Griselbrand", opps[0]);
        opps[0].setLife(40, null);
        opps[1].setLife(20, null);
        opps[2].setLife(20, null);
        runTurn();
        for (final Player p : opps) {
            AssertJUnit.assertTrue(p + " is at " + p.getLife(), p.getLife() <= 0);
        }
    }

    @Test(timeOut = 120000)
    public void whatTheKillsLeaveOverAttacksTheThird() {
        final Player[] opps = table();
        opps[0].setLife(20, null);
        opps[1].setLife(20, null);
        opps[2].setLife(200, null);
        runTurn();
        AssertJUnit.assertTrue("the third is at " + opps[2].getLife(), opps[1].getLife() <= 0 && opps[2].getLife() <= 160);
    }

    private long untapped() {
        return ai.getCreaturesInPlay().stream().filter(c -> !c.isTapped()).count();
    }

    @Test(timeOut = 120000)
    public void exaltedIsNotCountedForACrowd() {
        final Player[] opps = table();
        addCard("Noble Hierarch", ai);
        opps[0].setLife(40, null);
        opps[1].setLife(38, null);
        opps[2].setLife(200, null);
        runTurn();
        AssertJUnit.assertTrue("two die: " + opps[0].getLife() + " " + opps[1].getLife(), opps[0].getLife() <= 0 && opps[1].getLife() <= 0);
    }

    /** The usual attack counts as well, when it sends what one opponent doesn't need to the next. */
    @Test(timeOut = 120000)
    public void theUsualAttackDoesNotCountExaltedEither() {
        final Player[] opps = table();
        addCard("Noble Hierarch", ai);
        opps[0].setLife(30, null);
        opps[1].setLife(40, null);
        opps[2].setLife(200, null);
        game.getAction().checkStateEffects(true);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        final forge.game.combat.Combat combat = new forge.game.combat.Combat(ai);
        game.getPhaseHandler().setCombat(combat); // exalted is only looked at during combat
        ai.getCreaturesInPlay().stream().filter(Card::isToken).forEach(c -> combat.addAttacker(c, opps[0]));
        new AiAttackController(ai).spreadOverkill(combat);
        AssertJUnit.assertEquals("30 life and 3 to spare", 33, combat.getAttackersOf(opps[0]).size());
        AssertJUnit.assertEquals("40 life and 3 to spare", 43, combat.getAttackersOf(opps[1]).size());
        AssertJUnit.assertEquals("the others stay home", 0, combat.getAttackersOf(opps[2]).size());
    }

    @Test(timeOut = 120000)
    public void manaForOnePumpIsNotCountedForEach() {
        setUp("Mountain", 1);
        addCards("Dragon Hatchling", 25, ai);
        opp.setLife(20, null);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertNull("25 Hatchlings without power", AiAttackController.enoughToKill(ai.getCreaturesInPlay(), opp));
    }

    @Test(timeOut = 120000)
    public void tokensAttackBeforeWhatMatters() {
        final Player[] opps = table();
        final String[] stay = {"Scurry Oak", "Rosie Cotton of South Lane", "Serra Angel"};
        strong(stay);
        opps[0].setLife(40, null);
        opps[1].setLife(200, null);
        opps[2].setLife(200, null);
        runTurn();
        AssertJUnit.assertTrue("a kill", opps[0].getLife() <= 0);
        for (final String name : stay) {
            AssertJUnit.assertFalse(name + " stays home", ai.getCardsIn(ZoneType.Battlefield, name).getFirst().isTapped());
        }
    }

    private void strong(final String... names) {
        for (final String name : names) {
            final Card c = addCard(name, ai);
            c.addCounterInternal(forge.game.card.CounterEnumType.P1P1, 12, ai, false, null, null);
            c.setSickness(false);
        }
    }

    @Test(timeOut = 120000)
    public void piecesDoNotAttackWithoutAKill() {
        for (final Player p : table()) {
            p.setLife(900, null);
        }
        strong("Scurry Oak", "Rosie Cotton of South Lane");
        game.getAction().checkStateEffects(true);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        final forge.game.combat.Combat combat = new forge.game.combat.Combat(ai);
        AssertJUnit.assertTrue(CrowdAttack.declare(ai, combat));
        AssertJUnit.assertTrue(combat.getAttackers().size() >= 80);
        for (final Card c : combat.getAttackers()) {
            AssertJUnit.assertFalse(c + " attacks", c.getName().equals("Scurry Oak") || c.getName().startsWith("Rosie"));
        }
    }

    @Test(timeOut = 120000)
    public void whatMattersAttacksIfItIsNeededToKill() {
        setUp("Savannah", 1);
        final java.util.List<Card> crowd = addTokens("g_1_1_squirrel", 20, ai);
        final Card oak = addCard("Scurry Oak", ai);
        addCardToZone("Rosie Cotton of South Lane", ai, ZoneType.Library);
        oak.addCounterInternal(forge.game.card.CounterEnumType.P1P1, 12, ai, false, null, null);
        opp.setLife(18, null);
        crowd.add(0, oak);
        final java.util.List<Card> killers = AiAttackController.enoughToKill(crowd, opp);
        AssertJUnit.assertTrue("21 attackers, three of them blocked", killers != null && killers.size() == 21 && killers.contains(oak));
        opp.setLife(17, null);
        AssertJUnit.assertFalse("not needed", AiAttackController.enoughToKill(crowd, opp).contains(oak));
    }

    @Test(timeOut = 120000)
    public void onlyTheSpareOnesAttack() {
        final Player[] opps = table();
        addTokens("w_1_1_soldier", 110, opps[0]);
        for (final Player p : opps) {
            p.setLife(200, null);
        }
        runTurn();
        AssertJUnit.assertEquals("95 are needed at home" + log(), 95, untapped());
        AssertJUnit.assertTrue("5 hurt somebody", opps[1].getLife() + opps[2].getLife() == 395);
    }

    // ------------------------------------------------------------------------------------------------ what starts the loop

    @Test(timeOut = 120000)
    public void aTutorTakesTheReanimationSpell() {
        setUp("Swamp", 5, "Diabolic Tutor");
        addCard("Altar of Dementia", ai);
        addCard("Swamp", ai);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        library("Griselbrand", "Reanimate", "Archon of Cruelty");
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void theOutletComesBackFirst() {
        for (final String first : new String[] {"Reanimate", "Animate Dead"}) {
            setUp("Swamp", 5, first, "Necromancy");
            for (final String dead : new String[] {"Warren Soultrader", "Karmic Guide", "Sister Hospitaller", "Griselbrand"}) {
                addCardToZone(dead, ai, ZoneType.Graveyard);
            }
            addCard("Syr Konrad, the Grim", ai);
            runTurn();
            AssertJUnit.assertTrue("dead " + opp.getLife() + log(), opp.getLife() <= 0);
        }
    }

    @Test(timeOut = 120000)
    public void buriedAliveTakesTheOutletToo() {
        setUp("Swamp", 3, "Buried Alive");
        library("Archon of Cruelty", "Griselbrand", "Sun Titan", "Karmic Guide", "Sister Hospitaller", "Warren Soultrader");
        runTurn();
        AssertJUnit.assertTrue("the outlet" + log(), ai.getCardsIn(ZoneType.Graveyard).anyMatch(c -> c.getName().equals("Warren Soultrader")));
        AssertJUnit.assertTrue("and the returners", ai.getCardsIn(ZoneType.Graveyard).anyMatch(c -> c.getName().equals("Karmic Guide"))
                && ai.getCardsIn(ZoneType.Graveyard).anyMatch(c -> c.getName().equals("Sister Hospitaller")));
    }

    @Test(timeOut = 120000)
    public void unmarkedGraveTakesTheMissingOutlet() {
        // turn 10 of a recorded game: the Guide in play, the Hospitaller in the hand, and Unmarked Grave took something else
        setUp("Scrubland", 2, "Unmarked Grave", "Sister Hospitaller");
        addCard("Karmic Guide", ai);
        library("Archon of Cruelty", "Griselbrand", "Sun Titan", "Warren Soultrader");
        runTurn();
        AssertJUnit.assertTrue("the outlet" + log(), ai.getCardsIn(ZoneType.Graveyard).anyMatch(c -> c.getName().equals("Warren Soultrader")));
    }

    @Test(timeOut = 120000)
    public void theDrainThatDrawsStopsInTime() {
        // turn 5 of a recorded game: each round drew, and the library was empty before the opponents were dead
        setUp("Swamp", 2, "Gravecrawler");
        for (final String name : new String[] {"Warren Soultrader", "Teysa Karlov", "Blood Artist"}) {
            addCard(name, ai);
        }
        addCard("Liliana, Dreadhorde General", ai).setCounters(CounterEnumType.LOYALTY, 6);
        ai.setLife(40, null);
        opp.setLife(200, null);
        runTurn();
        AssertJUnit.assertTrue("the loop went on for a while: " + opp.getLife() + log(), opp.getLife() < 195);
        AssertJUnit.assertTrue("cards left: " + ai.getCardsIn(ZoneType.Library).size() + log(), ai.getCardsIn(ZoneType.Library).size() >= 8);
    }

    @Test(timeOut = 120000)
    public void reveillarkStartsItAsItLeaves() {
        // turn 8 of a recorded game: all of this was there, and Consecrated Sphinx was cast instead
        sefris(1);
        addCard("Altar of Dementia", ai);
        addCard("Reveillark", ai);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void aReturnerIsNotSacrificedForASpellOfTheWrongColours() {
        sefris(1, "Metamorphosis Fanatic");
        for (int i = 0; i < 6; i++) {
            addCard("Island", ai);
        }
        addCard("Altar of Dementia", ai);
        addCard("Sister Hospitaller", ai);
        runTurn();
        AssertJUnit.assertTrue("still there" + log(), ai.isCardInPlay("Sister Hospitaller"));
    }

    @Test(timeOut = 120000)
    public void theEchoOfAReturnerIsNotPaid() {
        // turn 9 of a recorded game: it took five of eight lands, and Syr Konrad had to wait
        sefris(5);
        final Card guide = addCard("Karmic Guide", ai);
        final SpellAbility echo = guide.getTriggers().stream().filter(t -> t.isKeyword(Keyword.ECHO)).findFirst().orElseThrow().ensureAbility();
        AssertJUnit.assertFalse(ai.getController().payCostToPreventEffect(new Cost("3 W W", true), echo, false, new PlayerCollection(ai)));
        AssertJUnit.assertTrue(ReturnerLoopPlan.refusesEcho(ai, echo));
    }

    @Test(timeOut = 120000)
    public void victimizeStartsItWithAllPiecesInTheGraveyard() {
        sefris(3, "Victimize");
        addCard("Syr Konrad, the Grim", ai);
        for (final String dead : new String[] {"Warren Soultrader", "Karmic Guide", "Sister Hospitaller", "Griselbrand"}) {
            addCardToZone(dead, ai, ZoneType.Graveyard);
        }
        addCard("Hedron Crab", ai);
        runTurn();
        AssertJUnit.assertTrue("dead " + opp.getLife() + log(), opp.getLife() <= 0);
    }

    @Test(timeOut = 120000)
    public void victimizeTakesTheOtherReturner() {
        // turn 9 of a recorded game
        sefris(3, "Victimize");
        addCard("Altar of Dementia", ai);
        addCard("Metamorphosis Fanatic", ai);
        addCard("Hedron Crab", ai);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        addCardToZone("Griselbrand", ai, ZoneType.Graveyard);
        assertMilled();
    }

    @Test(timeOut = 120000)
    public void reanimateDoesNotCostTheLastLife() {
        // a recorded game: Karmic Guide was returned with 5 life left
        sefris(1, "Reanimate");
        addCard("Altar of Dementia", ai);
        addCardToZone("Sister Hospitaller", ai, ZoneType.Graveyard);
        addCardToZone("Karmic Guide", ai, ZoneType.Graveyard);
        ai.setLife(5, null);
        runTurn();
        AssertJUnit.assertTrue("alive" + log(), ai.getLife() > 0);
        // another one: Jin-Gitaxias copied it, and the life was paid twice
        sefris(1, "Reanimate");
        addCard("Jin-Gitaxias, Progress Tyrant", ai);
        addCardToZone("Sun Titan", ai, ZoneType.Graveyard);
        addCardToZone("Archon of Cruelty", ai, ZoneType.Graveyard);
        ai.setLife(9, null);
        runTurn();
        AssertJUnit.assertTrue("alive" + log(), ai.getLife() > 0);
    }

    @Test(timeOut = 120000)
    public void incarnationTechniqueStartsIt() {
        setUp("Swamp", 5, "Incarnation Technique");
        addCard("Altar of Dementia", ai);
        for (final String dead : new String[] {"Karmic Guide", "Sister Hospitaller", "Griselbrand", "Archon of Cruelty", "Sun Titan"}) {
            addCardToZone(dead, ai, ZoneType.Graveyard);
        }
        assertMilled();
    }

    // ------------------------------------------------------------------------------------------------ punished draws

    @Test(timeOut = 120000)
    public void theLoopWaitsWhileDrawsArePunished() {
        setUp("Savannah", 3, "Rosie Cotton of South Lane");
        addCard("Scurry Oak", ai);
        addCard("Danny Pink", ai);
        addCard("Galadriel, Light of Valinor", ai);
        addCard("Orcish Bowmasters", opp);
        for (int i = 0; i < 40; i++) {
            library("Plains");
        }
        runTurn();
        final long draws = game.getGameLog().getAllEntries().stream().filter(e -> e.toString().contains("triggered Orcish Bowmasters")).count();
        AssertJUnit.assertTrue("punished draws: " + draws, draws <= 12);
        AssertJUnit.assertTrue("and it goes on afterwards: " + tokens() + log(), tokens() >= 20);
    }

    @Test(timeOut = 120000)
    public void noOptionalDrawsWhileTheyArePunished() {
        setUp("Savannah", 8, "Llanowar Elves", "Elvish Mystic");
        addCard("Scurry Oak", ai);
        addCard("Rosie Cotton of South Lane", ai);
        addCard("Beast Whisperer", ai);
        addCard("Staff of Domination", ai);
        addCard("Orcish Bowmasters", opp);
        runTurn();
        AssertJUnit.assertEquals("no card is drawn" + log(), 40, ai.getCardsIn(ZoneType.Library).size());
    }

    @Test(timeOut = 120000)
    public void theDrawsOfASacrificeLoopEndAtASafeLife() {
        for (final String punisher : new String[] {"Orcish Bowmasters", "Sheoldred, the Apocalypse"}) {
            setUp("Swamp", 3);
            addCard("Gravecrawler", ai);
            addCard("Carrion Feeder", ai);
            addCard("Phyrexian Altar", ai);
            addCard("Midnight Reaper", ai);
            addCard(punisher, opp);
            runTurn();
            AssertJUnit.assertTrue("life " + ai.getLife() + log(), ai.getLife() >= 10);
        }
    }
}
