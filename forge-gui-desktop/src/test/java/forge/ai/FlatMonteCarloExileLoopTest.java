package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/** Abdel Adrian with two permanents that exile until they leave: the loop has to start, make Soldiers and stop. */
public class FlatMonteCarloExileLoopTest extends AITest {
    private Game game;
    private Player ai;
    private Player opp;

    private void setUp(final int lands, final String... hand) {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (int i = 0; i < 60; i++) {
            addCardToZone("Plains", ai, ZoneType.Library);
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        addCards("Plains", lands, ai);
        for (final String name : hand) {
            addCardToZone(name, ai, ZoneType.Hand);
        }
    }

    private int soldiers() {
        int result = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.isToken()) { result++; }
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
        AssertJUnit.assertTrue("enough to kill: " + soldiers() + " Soldiers" + log(), soldiers() >= opp.getLife() + 10);
        AssertJUnit.assertTrue("not without end: " + soldiers() + " Soldiers", soldiers() < 100);
        AssertJUnit.assertTrue("Abdel is there at the end", ai.isCardInPlay("Abdel Adrian, Gorion's Ward"));
        AssertJUnit.assertTrue("and the stack is empty", game.getStack().isEmpty());
    }

    @Test(timeOut = 120000)
    public void warpedStalkerAndJourneyWithAbdelInPlay() {
        setUp(4, "All-Fates Stalker", "Journey to Nowhere");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theOlderRingsWithTheirReturnTrigger() {
        setUp(6, "Fiend Hunter", "Oblivion Ring");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void abdelTakesTheRingInPlayAndTheSecondFollows() {
        setUp(8, "Abdel Adrian, Gorion's Ward", "Werefox Bodyguard");
        addCard("Oblivion Ring", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theManaRocksMakeSoldiersToo() {
        setUp(4, "All-Fates Stalker", "Journey to Nowhere");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Sol Ring", ai);
        addCard("Candlekeep Sage", ai);
        assertLooped();
        AssertJUnit.assertTrue("Sol Ring stays or comes back", ai.isCardInPlay("Sol Ring"));
        AssertJUnit.assertTrue("no more cards drawn than needed", ai.getCardsIn(ZoneType.Library).size() > 20);
    }

    @Test(timeOut = 120000)
    public void aLongLoopIsNoDraw() {
        setUp(4, "All-Fates Stalker", "Journey to Nowhere");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        opp.setLife(90, null);
        runTurn();
        AssertJUnit.assertFalse("the AI chooses to go on, so it is no draw", game.isGameOver());
        AssertJUnit.assertTrue("a hundred rounds: " + soldiers(), soldiers() >= 100);
    }

    @Test(timeOut = 120000)
    public void theAngelLoopIsNoDraw() {
        setUp(5, "Abdel Adrian, Gorion's Ward");
        addCard("Soulherder", ai).addCounterInternal(CounterEnumType.P1P1, 2, ai, false, null, null); // so that Abdel leaves it
        addCard("Restoration Angel", ai);
        addCard("Prized Statue", ai);
        opp.setLife(400, null);
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        for (int i = 0; i < 6000 && !game.isGameOver() && game.getPhaseHandler().getPlayerTurn() == ai; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertFalse("no draw with " + soldiers() + " Soldiers", game.isGameOver());
        AssertJUnit.assertTrue("it did go round: " + soldiers() + log(), soldiers() > 60);
        AssertJUnit.assertTrue("and ended: " + soldiers(), game.getPhaseHandler().getPlayerTurn() == opp);
    }

    @Test(timeOut = 120000)
    public void theRingsWaitUntilBothCanBePaid() {
        setUp(3, "All-Fates Stalker", "Journey to Nowhere");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Serra Angel", opp);
        runTurn();
        AssertJUnit.assertEquals("three lands pay for one of them only", 0, soldiers());
        AssertJUnit.assertTrue("so both are kept", ai.getCardsIn(ZoneType.Hand).size() >= 2);
    }
}
