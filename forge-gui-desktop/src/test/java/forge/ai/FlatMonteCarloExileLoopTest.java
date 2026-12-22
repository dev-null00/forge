package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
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
    public void gloriousProtectorIsARingToo() {
        // turn 6 of a recorded game, which was won on turn 12
        setUp(7, "Glorious Protector", "Fiend Hunter", "Candlekeep Sage");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theLoopOfAnEarlierTurnGoesOn() {
        // turn 8 of a recorded game: Abdel was under Fiend Hunter, and Journey to Nowhere stayed in the hand
        setUp(5, "Fiend Hunter", "Journey to Nowhere");
        final Card abdel = addCard("Abdel Adrian, Gorion's Ward", ai);
        final Card hunter = ai.getCardsIn(ZoneType.Hand, "Fiend Hunter").get(0);
        ai.getZone(ZoneType.Hand).remove(hunter);
        ai.getZone(ZoneType.Battlefield).add(hunter);
        ai.getZone(ZoneType.Battlefield).remove(abdel);
        ai.getZone(ZoneType.Exile).add(abdel);
        hunter.addExiledCard(abdel);
        abdel.setExiledWith(hunter);
        abdel.setExiledBy(ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theLoopWaitsForTheColours() {
        // turn 6 of a recorded game: six mana, but only three of it white
        setUp(3, "Werefox Bodyguard", "Fiend Hunter");
        addCards("Island", 3, ai);
        addCard("Abdel Adrian, Gorion's Ward", ai);
        runTurn();
        AssertJUnit.assertTrue("Abdel stays" + log(), ai.isCardInPlay("Abdel Adrian, Gorion's Ward"));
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
        angelLoop(400);
        AssertJUnit.assertTrue("it did go round: " + soldiers() + log(), soldiers() > 60);
    }

    @Test(timeOut = 120000)
    public void theAngelLoopStopsWithEnoughSoldiers() {
        angelLoop(20);
        AssertJUnit.assertTrue("enough and not many more: " + soldiers(), soldiers() >= 30 && soldiers() < 45);
    }

    @Test(timeOut = 120000)
    public void theGuardianAndABlink() {
        // turn 8 of a recorded game, in which the Guardian was cast and the blink went on another creature a turn later
        setUp(6, "Felidar Guardian", "Justiciar's Portal");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Candlekeep Sage", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theBlinkWaitsForTheGuardian() {
        setUp(3, "Felidar Guardian", "Justiciar's Portal");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Candlekeep Sage", ai);
        runTurn();
        AssertJUnit.assertTrue("the blink is kept" + log(), holds("Justiciar's Portal"));
    }

    @Test(timeOut = 120000)
    public void theGuardianIsAlreadyInPlay() {
        setUp(3, "Abdel Adrian, Gorion's Ward", "Ghostly Flicker");
        addCards("Tundra", 5, ai);
        addCard("Felidar Guardian", ai);
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void theAngelAndTheHerder() {
        setUp(4, "Restoration Angel", "Mind Stone");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Soulherder", ai);
        runTurn();
        for (int i = 0; i < 6000 && !game.isGameOver() && game.getPhaseHandler().getPlayerTurn() == ai; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertTrue("enough to kill: " + soldiers() + log(), soldiers() >= opp.getLife() + 10);
    }

    /** Soulherder blinks Abdel, who has Restoration Angel under him: played until the opponent's turn. */
    private void angelLoop(final int life, final String... more) {
        setUp(5, "Abdel Adrian, Gorion's Ward");
        addCard("Soulherder", ai).addCounterInternal(CounterEnumType.P1P1, 2, ai, false, null, null); // so that Abdel leaves it
        addCard("Restoration Angel", ai);
        addCard("Prized Statue", ai);
        for (final String name : more) {
            addCard(name, ai);
        }
        opp.setLife(life, null);
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        for (int i = 0; i < 6000 && !game.isGameOver() && game.getPhaseHandler().getPlayerTurn() == ai; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertFalse("no draw with " + soldiers() + " Soldiers", game.isGameOver());
        AssertJUnit.assertTrue("and ended: " + soldiers(), game.getPhaseHandler().getPlayerTurn() == opp);
    }

    @Test(timeOut = 120000)
    public void theAngelLoopDoesNotDrawTheLibrary() {
        // turn 8 of a recorded game: what draws a card came back each round, until no card was left to draw
        angelLoop(90, "Lembas", "Cryogen Relic");
        AssertJUnit.assertTrue("cards left: " + ai.getCardsIn(ZoneType.Library).size(), ai.getCardsIn(ZoneType.Library).size() > 20);
    }

    @Test(timeOut = 120000)
    public void recruiterFetchesTheMissingRing() {
        setUp(4, "Recruiter of the Guard", "Journey to Nowhere");
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Serra Angel", opp);
        for (final String name : new String[] {"Venser, Shaper Savant", "Werefox Bodyguard", "Soulherder", "Witch Enchanter"}) {
            addCardToZone(name, ai, ZoneType.Library);
        }
        runTurn();
        AssertJUnit.assertTrue("Bodyguard is in the hand" + log(), holds("Werefox Bodyguard"));
        AssertJUnit.assertTrue("Journey is kept for it" + log(), holds("Journey to Nowhere"));
    }

    @Test(timeOut = 120000)
    public void muddleIsTransmutedForTheMissingRing() {
        setUp(0, "Muddle the Mixture", "Werefox Bodyguard");
        addCards("Tundra", 4, ai);
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Serra Angel", opp);
        for (final String name : new String[] {"Mind Stone", "Journey to Nowhere", "Counterspell"}) {
            addCardToZone(name, ai, ZoneType.Library);
        }
        runTurn();
        AssertJUnit.assertTrue("Journey is in the hand" + log(), holds("Journey to Nowhere"));
        AssertJUnit.assertTrue("Bodyguard is kept for it" + log(), holds("Werefox Bodyguard"));
    }

    @Test(timeOut = 120000)
    public void aRingIsUsedWhenTheOpponentIsAboutToKill() {
        setUp(2, "Recruiter of the Guard", "Journey to Nowhere");
        addCardToZone("Werefox Bodyguard", ai, ZoneType.Library);
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Serra Angel", opp);
        ai.setLife(4, null);
        runTurn();
        AssertJUnit.assertFalse("Journey stops the Angel" + log(), holds("Journey to Nowhere"));
    }

    @Test(timeOut = 120000)
    public void abdelTakesTheRingInPlayForTheNextTurn() {
        setUp(5, "Abdel Adrian, Gorion's Ward", "Werefox Bodyguard");
        addCard("Oblivion Ring", ai);
        runTurn();
        AssertJUnit.assertFalse("Oblivion Ring is under Abdel" + log(), ai.isCardInPlay("Oblivion Ring"));
        AssertJUnit.assertTrue("Bodyguard waits" + log(), holds("Werefox Bodyguard"));
    }

    @Test(timeOut = 120000)
    public void chromeMoxDoesNotTakeARing() {
        setUp(3, "Werefox Bodyguard", "Journey to Nowhere");
        addCards("Plains", 2, ai);
        final Card abdel = addCard("Abdel Adrian, Gorion's Ward", ai);
        under(abdel, "Chrome Mox"); // comes back when the Bodyguard exiles Abdel
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void gloriousProtectorDoesNotTakeAPiece() {
        setUp(3, "Werefox Bodyguard");
        final Card abdel = addCard("Abdel Adrian, Gorion's Ward", ai);
        under(abdel, "Oblivion Ring");
        under(abdel, "Glorious Protector");
        assertLooped();
    }

    @Test(timeOut = 120000)
    public void aFetchedRingIsKept() {
        setUp(0, "Muddle the Mixture");
        addCards("Tundra", 5, ai);
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCard("Serra Angel", opp);
        addCardToZone("Journey to Nowhere", ai, ZoneType.Library);
        runTurn();
        AssertJUnit.assertTrue("Journey was fetched and waits" + log(), holds("Journey to Nowhere"));
    }

    @Test(timeOut = 120000)
    public void aRingWaitsForTheLoopInsteadOfAManaCreature() {
        setUp(3, "Fiend Hunter");
        addCardToZone("Abdel Adrian, Gorion's Ward", ai, ZoneType.Command);
        addCard("Elvish Mystic", opp);
        runTurn();
        AssertJUnit.assertFalse("half of the combo is not spent on an Elvish Mystic" + log(), ai.isCardInPlay("Fiend Hunter"));
    }

    @Test(timeOut = 120000)
    public void aRingIsCastAgainstCreaturesThatAreAboutToKill() {
        setUp(3, "Fiend Hunter");
        addCardToZone("Abdel Adrian, Gorion's Ward", ai, ZoneType.Command);
        addCard("Griselbrand", opp);
        ai.setLife(10, null);
        runTurn();
        AssertJUnit.assertTrue("Fiend Hunter takes Griselbrand" + log(), ai.isCardInPlay("Fiend Hunter"));
    }

    @Test(timeOut = 120000)
    public void withoutTheLoopAbdelLeavesTheManaRocks() {
        setUp(5, "Abdel Adrian, Gorion's Ward");
        addCard("Azorius Signet", ai);
        addCard("Star Compass", ai);
        runTurn();
        AssertJUnit.assertTrue("Abdel is cast" + log(), ai.isCardInPlay("Abdel Adrian, Gorion's Ward"));
        AssertJUnit.assertTrue("and exiles no mana" + log(), ai.isCardInPlay("Azorius Signet") && ai.isCardInPlay("Star Compass"));
    }

    @Test(timeOut = 120000)
    public void theBlinksDrawWithTheSage() {
        // turns 11 to 13 of a recorded game: the blink stayed in the hand, with twelve mana and nothing else to do
        setUp(3, "Ghostly Flicker", "Counterspell");
        addCards("Tundra", 7, ai);
        ai.addCommander(addCard("Abdel Adrian, Gorion's Ward", ai));
        addCard("Candlekeep Sage", ai);
        final int library = ai.getCardsIn(ZoneType.Library).size();
        runTurn();
        AssertJUnit.assertFalse("the blink is used" + log(), holds("Ghostly Flicker"));
        AssertJUnit.assertTrue("two cards" + log(), ai.getCardsIn(ZoneType.Library).size() <= library - 2);
        AssertJUnit.assertTrue("Abdel is there at the end", ai.isCardInPlay("Abdel Adrian, Gorion's Ward"));
    }

    /** Puts the card into exile until Abdel leaves the battlefield, by his own trigger. */
    private void under(final Card abdel, final String name) {
        final Card c = addCard(name, ai);
        final forge.game.spellability.SpellAbility sa = abdel.getTriggers().get(0).ensureAbility();
        sa.setActivatingPlayer(ai);
        final Card moved = game.getAction().exile(c, sa, null);
        abdel.addExiledCard(moved);
        moved.setExiledWith(abdel);
        moved.setExiledBy(ai);
        abdel.addLeavesPlayCommand(() -> game.getAction().moveToPlay(moved, ai, null, null));
    }

    private boolean holds(final String name) {
        return ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals(name));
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

    @Test(timeOut = 120000)
    public void theRingsAreNotDiscarded() {
        setUp(3, "Journey to Nowhere", "Fiend Hunter", "Swords to Plowshares", "Azorius Signet");
        addCardToZone("Abdel Adrian, Gorion's Ward", ai, ZoneType.Command);
        final CardCollection hand = new CardCollection(ai.getCardsIn(ZoneType.Hand));
        for (final Card c : ((PlayerControllerAi) ai.getController()).getAi().getCardsToDiscard(1, 1, hand, null)) {
            AssertJUnit.assertFalse(c.getName(), c.getName().equals("Journey to Nowhere") || c.getName().equals("Fiend Hunter"));
        }
    }

    @Test(timeOut = 120000)
    public void theMissingRingIsSearchedFor() {
        // transmute for three, and Journey to Nowhere and Fiend Hunter for five
        setUp(8, "Fiend Hunter", "Muddle the Mixture");
        addCards("Island", 3, ai);
        addCard("Abdel Adrian, Gorion's Ward", ai);
        addCardToZone("Journey to Nowhere", ai, ZoneType.Library);
        assertLooped();
    }
}
