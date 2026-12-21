package forge.ai;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.testng.annotations.Test;

import com.google.common.collect.Lists;

import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameLogEntry;
import forge.game.GameLogEntryType;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.GoldfishOpponent;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

/**
 * Plays a whole goldfish game headlessly, with an AI standing in for the human seat.
 */
public class GoldfishModeTest extends AITest {

    private static Deck hasteDeck() {
        final Deck deck = new Deck("Goldfish test deck");
        deck.getMain().add("Mountain", 20);
        deck.getMain().add("Raging Goblin", 40);
        return deck;
    }

    @Test(timeOut = 120000)
    public void testGoldfishDoesNothingAndDies() {
        final List<RegisteredPlayer> players = Lists.newArrayList();
        final RegisteredPlayer attacker = new RegisteredPlayer(hasteDeck())
                .setPlayer(new LobbyPlayerAi("Tester", null));
        players.add(attacker);
        players.addAll(GoldfishOpponent.register(EnumSet.noneOf(GameType.class), 1));

        final GameRules rules = new GameRules(GameType.Goldfish);
        rules.setGamesPerMatch(1);

        final Match match = new Match(rules, players, "Goldfish test");
        final Game game = match.createGame();
        game.setNoGUIUser();

        final Player goldfish = game.getPlayers().get(1);
        assertEquals(goldfish.getStartingLife(), 20);

        match.startGame(game);

        assertTrue(game.isGameOver(), "game should have finished");
        assertTrue(goldfish.hasLost(), "the goldfish should have lost");

        // it never played a land or a spell, so it never controlled a permanent
        assertEquals(goldfish.getCardsIn(ZoneType.Battlefield).size(), 0, "goldfish put something onto the battlefield");
        // and it lost to damage rather than to running out of cards
        assertTrue(goldfish.getLife() <= 0, "goldfish should have been killed, life was " + goldfish.getLife());
        assertTrue(goldfish.getCardsIn(ZoneType.Library).size() > 0, "goldfish decked itself");
    }

    private static Game playGame(final Deck deck, final Set<GameType> variants, final int opponents,
            final Consumer<Game> setup) {
        final RegisteredPlayer tester = RegisteredPlayer.forVariants(opponents + 1, variants, deck, null, false, null, null)
                .setPlayer(new LobbyPlayerAi("Tester", null));
        final List<RegisteredPlayer> players = Lists.newArrayList(tester);
        players.addAll(GoldfishOpponent.register(variants, opponents));

        final GameRules rules = new GameRules(GameType.Goldfish);
        rules.setGamesPerMatch(1);
        rules.setAppliedVariants(variants);

        final Match match = new Match(rules, players, "Goldfish test");
        final Game game = match.createGame();
        game.setNoGUIUser();
        match.startGame(game, () -> {
            GoldfishOpponent.preventOpponentDamage(game.getPlayers().get(0));
            setup.accept(game);
        });
        return game;
    }

    private static Deck landDeck() {
        final Deck deck = new Deck("Lands");
        deck.getMain().add("Mountain", 60);
        return deck;
    }

    @Test(timeOut = 120000)
    public void testTriggersFireAgainstThreeCommanderOpponents() {
        final Deck deck = landDeck();
        deck.getOrCreate(DeckSection.Commander).add("Zurgo Bellstriker", 1);

        final Game game = playGame(deck, EnumSet.of(GameType.Commander), 3, g -> {
            final Player tester = g.getPlayers().get(0);
            assertEquals(tester.getCommanders().size(), 1);
            addCard("Hellrider", tester);         // attack trigger
            addCard("Thieving Magpie", tester);   // combat damage trigger
            addCard("Viseling", tester);          // each opponent's upkeep
        });

        final List<String> resolved = game.getGameLog().getLogEntries(GameLogEntryType.STACK_RESOLVE).stream()
                .map(GameLogEntry::message).collect(Collectors.toList());
        for (final String name : List.of("Hellrider", "Thieving Magpie", "Viseling")) {
            assertTrue(resolved.stream().anyMatch(m -> m.contains(name)), name + " never triggered: " + resolved);
        }

        final List<Player> all = game.getRegisteredPlayers();
        assertEquals(all.size(), 4);
        for (final Player goldfish : all.subList(1, 4)) {
            assertEquals(goldfish.getStartingLife(), 40);
            assertTrue(goldfish.hasLost(), goldfish + " should have lost");
            assertTrue(goldfish.getLife() <= 0, goldfish + " should have been killed by damage");
        }
        assertEquals(all.get(0).getLife(), 40);
    }

    @Test(timeOut = 120000)
    public void testForcedAttackDealsNoDamage() {
        final Game game = playGame(landDeck(), EnumSet.noneOf(GameType.class), 1,
                g -> addCard("Juggernaut", g.getPlayers().get(1))); // attacks each combat if able

        assertTrue(game.getGameLog().getLogEntries(GameLogEntryType.COMBAT).stream()
                .anyMatch(e -> e.message().contains("Juggernaut")), "Juggernaut never attacked");
        // the tester only has lands, so it is the one to run out of cards
        assertEquals(game.getRegisteredPlayers().get(0).getLife(), 20);
    }

    @Test
    public void testGoldfishTakesTheFormatsStartingLife() {
        assertEquals(startingLife(EnumSet.noneOf(GameType.class), 1), 20);
        assertEquals(startingLife(EnumSet.of(GameType.Commander), 1), 40);
        assertEquals(startingLife(EnumSet.of(GameType.Brawl), 1), 25);
        assertEquals(startingLife(EnumSet.of(GameType.Brawl), 3), 30);
        assertEquals(startingLife(EnumSet.of(GameType.TinyLeaders), 1), 25);
        assertEquals(startingLife(EnumSet.of(GameType.Oathbreaker), 1), 20);
    }

    private static int startingLife(final Set<GameType> variants, final int opponents) {
        return GoldfishOpponent.register(variants, opponents).get(0).getStartingLife();
    }
}
