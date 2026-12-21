package forge.view;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.gamemodes.match.GoldfishOpponent;
import forge.gamemodes.match.HostedMatch;
import forge.gui.GuiBase;
import forge.gui.interfaces.IGuiGame;
import forge.localinstance.properties.ForgeConstants;
import forge.localinstance.properties.ForgePreferences;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.player.LobbyPlayerHuman;
import forge.player.PlayerControllerHuman;
import forge.util.MyRandom;

/** Command line mode to play a single game over stdin and stdout, against AI decks, goldfish or other seats. */
public final class PlayMatch {
    private PlayMatch() { }

    /** Where a player who isn't the AI types and reads. */
    record Seat(BufferedReader in, PrintStream out) { }

    public static void play(final String[] args) {
        final Map<String, List<String>> params = SimulateMatch.parseParams(args);
        if (params == null || !params.containsKey("d") || params.get("d").isEmpty()) {
            argumentHelp();
            return;
        }
        FModel.initialize(null, null);

        if (params.containsKey("s")) {
            MyRandom.setRandom(new Random(Long.parseLong(params.get("s").get(0))));
        }
        final GameType format = SimulateMatch.gameTypeFrom(params);
        final String deckDir = params.containsKey("D") ? params.get("D").get(0) : null;

        final List<Deck> decks = new ArrayList<>();
        for (final String name : params.get("d")) {
            final Deck deck = SimulateMatch.deckFromCommandLineParameter(name, format, deckDir);
            if (deck == null) {
                System.out.println("Could not load deck - " + name + ", match cannot start");
                return;
            }
            final String problem = format.getDeckFormat().getDeckConformanceProblem(deck);
            if (problem != null) {
                System.out.println("Warning: " + deck.getName() + " is not a legal " + format + " deck: it " + problem);
            }
            decks.add(deck);
        }
        final int goldfish = SimulateMatch.goldfishFrom(params);
        if (decks.size() == 1 && goldfish == 0) {
            System.out.println("No opponent: add a second deck for the AI, or -g to goldfish");
            return;
        }

        final int seatCount = params.containsKey("p") && !params.get("p").isEmpty() ? Integer.parseInt(params.get("p").get(0)) : 1;
        if (seatCount < 1 || seatCount > decks.size()) {
            System.out.println("-p needs a deck for each of the " + seatCount + " seats");
            return;
        }
        final List<Seat> seats = new ArrayList<>();
        seats.add(new Seat(new BufferedReader(new InputStreamReader(System.in)), System.out));
        try {
            for (int i = 2; i <= seatCount; i++) {
                if (!params.containsKey("S")) {
                    System.out.println("Several seats need -S, use forge-cli start");
                    return;
                }
                seats.add(openSeat(new File(params.get("S").get(0), "seat-" + i)));
            }
        } catch (final IOException e) {
            System.out.println("Could not open the seats: " + e.getMessage());
            return;
        }
        GameRecorder recorder = null;
        if (params.containsKey("R")) {
            try {
                recorder = new GameRecorder(new File(params.get("R").get(0)), decks);
                System.out.println("Recording to " + recorder.getDir());
            } catch (final IOException e) {
                System.out.println("The game is not recorded: " + e.getMessage());
            }
        }
        play(decks, format, goldfish, seats, recorder);
    }

    /** Uses the named pipe "in" and the file "out" in the given directory. */
    private static Seat openSeat(final File dir) throws IOException {
        // Opened for writing as well, or opening would wait for a writer and reading would end with it
        final RandomAccessFile in = new RandomAccessFile(new File(dir, "in"), "rw");
        return new Seat(new BufferedReader(new InputStreamReader(new FileInputStream(in.getFD()), StandardCharsets.UTF_8)),
                new PrintStream(new BufferedOutputStream(new FileOutputStream(new File(dir, "out"), true)), false, StandardCharsets.UTF_8));
    }

    private static void argumentHelp() {
        System.out.println("Syntax: forge.exe play -d <deck[.dck]> [<opponent[.dck]> ...] -g [G] -p [P] -f [F] -s [S] -D [D] -R [R]");
        System.out.println("\tplay - play a game yourself on the console; type help during the game for the commands");
        System.out.println("\tdeck - the deck you play: a deck name, a file name in the format's deck folder, or an absolute path");
        System.out.println("\topponent - decks for AI opponents");
        System.out.println("\tG - goldfish: add G opponents (default 1) that do nothing");
        System.out.println("\tP - play the first P decks yourself instead of the AI, each from a seat of its own; needs forge-cli start");
        System.out.println("\tF - format, defaults to constructed");
        System.out.println("\tS - RNG seed");
        System.out.println("\tD - absolute directory to load decks from");
        System.out.println("\tR - absolute directory in which to record the game, in a folder of its own");
    }

    /** The name of the deck without its version, as it is in almost every line of the output. */
    private static String seatName(final List<Deck> decks, final int seat) {
        final List<String> names = decks.stream().map(d -> d.getName().replaceFirst(" - .*", "")).toList();
        final String name = names.get(seat);
        return Collections.frequency(names, name) == 1 ? name : name + " " + (seat + 1);
    }

    /**
     * Plays one game with a deck for each seat, against an AI for each further deck and the given number of goldfish.
     * Blocks until the game is over or the player quits. The recorder may be null.
     */
    static Game play(final List<Deck> decks, final GameType format, final int goldfish, final List<Seat> seats, final GameRecorder recorder) {
        final Set<GameType> variants = SimulateMatch.variantsOf(format);
        final int playerCount = decks.size() + goldfish;
        final List<RegisteredPlayer> players = new ArrayList<>();
        final boolean onlyGoldfish = decks.size() == 1;
        final Map<RegisteredPlayer, IGuiGame> guis = new LinkedHashMap<>();
        final List<ConsoleGuiGame> consoles = new ArrayList<>();
        for (int i = 0; i < decks.size(); i++) {
            final Deck deck = decks.get(i);
            final RegisteredPlayer player = variants.isEmpty() ? new RegisteredPlayer(deck)
                    : RegisteredPlayer.forVariants(playerCount, variants, deck, null, false, null, null);
            if (i < seats.size()) {
                player.setPlayer(new ConsolePlayer(seats.size() == 1 ? "Human" : seatName(decks, i)));
                final ConsoleGuiGame gui = new ConsoleGuiGame(seats.get(i).in(), seats.get(i).out(), !onlyGoldfish);
                consoles.add(gui);
                guis.put(player, gui);
            } else {
                player.setPlayer(GamePlayerUtil.createAiPlayer("Ai(" + i + ")-" + deck.getName()));
            }
            players.add(player);
        }
        final RegisteredPlayer human = players.get(0);
        players.addAll(GoldfishOpponent.register(variants, goldfish));

        final String undoMode = FModel.getPreferences().getPref(FPref.UI_UNDO_MODE);
        overridePreferences(seats.size());

        final GuiConsole console = new GuiConsole();
        consoles.forEach(gui -> {
            gui.setSeats(consoles);
            gui.setRecorder(recorder);
        });
        console.setGui(consoles.get(0));
        GuiBase.setInterface(console);

        final GameRules rules = new GameRules(onlyGoldfish ? GameType.Goldfish : format);
        rules.setGamesPerMatch(1);
        final HostedMatch match = console.hostMatch();
        if (onlyGoldfish) {
            match.setStartGameHook(() -> match.getGame().getPlayers().stream()
                    .filter(p -> p.getRegisteredPlayer() == human)
                    .forEach(GoldfishOpponent::preventOpponentDamage));
        }

        // The engine recognizes its game thread by name, and runs everything inline when started on it
        seats.forEach(s -> s.out().println("=== Forge: type help for the commands ==="));
        final Thread thread = new Thread(() -> {
            try {
                match.startMatch(rules, variants, players, guis, null);
            } catch (final ConsoleGuiGame.QuitException e) {
                seats.forEach(s -> s.out().println("Quit."));
            }
        }, "Game Console");
        thread.start();
        try {
            thread.join();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (recorder != null) { recorder.finish(); }
        FModel.getPreferences().setPref(FPref.UI_UNDO_MODE, undoMode);
        seats.forEach(s -> s.out().flush());
        return match.getGame();
    }

    /** In memory only: nothing on this path saves the preferences, so the user's settings stay as they are. */
    private static void overridePreferences(final int seatCount) {
        final ForgePreferences prefs = FModel.getPreferences();
        if (StringUtils.isBlank(prefs.getPref(FPref.PLAYER_NAME))) {
            prefs.setPref(FPref.PLAYER_NAME, "Human"); // or the match would ask for one, and save it
        }
        prefs.setPref(FPref.UI_SHOW_ACTIONABLE_HIGHLIGHTS, true); // the list of playable cards
        prefs.setPref(FPref.UI_SELECT_FROM_CARD_DISPLAYS, false); // ask with lists instead of card windows
        prefs.setPref(FPref.UI_MANA_LOST_PROMPT, false); // would ask from a second thread
        prefs.setPref(FPref.UI_RECORD_REPLAYS, false);
        if (seatCount > 1) {
            prefs.setPref(FPref.UI_UNDO_MODE, ForgeConstants.UNDO_MODE_FREE);
        }
        prefs.setPref(FPref.YIELD_AUTO_PASS_NO_ACTIONS, false);
        prefs.setPref(FPref.YIELD_DECLINE_SCOPE_STACK_YIELD, "NEVER");
        prefs.setPref(FPref.YIELD_DECLINE_SCOPE_NO_ACTIONS, "NEVER");
        prefs.setPref(FPref.YIELD_SKIP_PHASE_DELAY, true);
        prefs.setPref(FPref.YIELD_SKIP_RESOLVE_DELAY, true);
    }

    /** A human player whose games don't count towards the user's achievements. */
    private static final class ConsolePlayer extends LobbyPlayerHuman {
        ConsolePlayer(final String name) {
            super(name);
        }

        @Override
        public Player createIngamePlayer(final Game game, final int id) {
            final Player player = new Player(getName(), game, id);
            player.setFirstController(new PlayerControllerHuman(game, player, this) {
                @Override
                public void updateAchievements() { }
            });
            return player;
        }
    }
}
