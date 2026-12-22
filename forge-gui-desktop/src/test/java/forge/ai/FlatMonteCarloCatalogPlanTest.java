package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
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
    public void theSpawnPayForTheOak() {
        setUp("Savannah", 6, "Mighty Mutanimals", "Green Sun's Zenith");
        addCard("Basking Broodscale", ai);
        library("Scurry Oak", "Beast Whisperer", "Thrasios, Triton Hero");
        runTurn();
        AssertJUnit.assertTrue("the Oak makes Squirrels too: " + tokens() + log(), ai.isCardInPlay("Scurry Oak") && tokens() >= 45);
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
        AssertJUnit.assertTrue("Spawn: " + tokens() + log(), tokens() >= 35 && tokens() <= 45);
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
}
