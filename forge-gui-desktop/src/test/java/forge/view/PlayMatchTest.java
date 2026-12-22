package forge.view;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.ai.AITest;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameType;
import forge.game.player.Player;
import forge.gui.GuiBase;
import forge.gui.interfaces.IGuiBase;
import forge.localinstance.properties.ForgePreferences;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

/** Plays games through the console, answering each prompt from the text it printed. */
public class PlayMatchTest extends AITest {
    private static final List<FPref> OVERRIDDEN = List.of(FPref.PLAYER_NAME, FPref.UI_SHOW_ACTIONABLE_HIGHLIGHTS,
            FPref.UI_SELECT_FROM_CARD_DISPLAYS, FPref.UI_MANA_LOST_PROMPT, FPref.UI_RECORD_REPLAYS,
            FPref.YIELD_AUTO_PASS_NO_ACTIONS, FPref.YIELD_DECLINE_SCOPE_STACK_YIELD, FPref.YIELD_DECLINE_SCOPE_NO_ACTIONS,
            FPref.YIELD_SKIP_PHASE_DELAY, FPref.YIELD_SKIP_RESOLVE_DELAY);

    private IGuiBase previousGui;
    private List<String> previousPrefs;

    @BeforeMethod(dependsOnMethods = "initializeModel")
    public void remember() {
        previousGui = GuiBase.getInterface();
        final ForgePreferences prefs = FModel.getPreferences();
        previousPrefs = OVERRIDDEN.stream().map(prefs::getPref).toList();
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        GuiBase.setInterface(previousGui);
        for (int i = 0; i < OVERRIDDEN.size(); i++) {
            FModel.getPreferences().setPref(OVERRIDDEN.get(i), previousPrefs.get(i));
        }
    }

    /** Output of a game whose every prompt is answered by the given function of the text since the last answer. */
    private static final class Session {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private String output = "";
        private Game game;

        Session(final Deck deck, final int goldfish, final Function<String, String> player) {
            final BufferedReader in = new BufferedReader(new StringReader("")) {
                private int answers;

                @Override
                public String readLine() {
                    final String all = bytes.toString();
                    assertTrue(all.endsWith(ConsoleGuiGame.PROMPT), "asked for input without a prompt");
                    assertTrue(++answers < 2000, "the game does not get anywhere");
                    final String news = all.substring(output.length());
                    output = all;
                    return player.apply(news);
                }
            };
            game = PlayMatch.play(List.of(deck), GameType.Constructed, goldfish,
                    List.of(new PlayMatch.Seat(in, new PrintStream(bytes, true))), null);
            output = bytes.toString();
        }
    }

    private static String find(final String text, final String regex) {
        final Matcher m = Pattern.compile(regex).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** The first card of a list like Playable, which has only the numbers of cards that are known. */
    private static String firstId(final String text, final String list) {
        return find(text, list + "[^:\\n]*: (?:[^(\\n]*\\()?(\\d+)");
    }

    private static boolean hasPriority(final String prompt) {
        return prompt.contains("[ok = pass") || prompt.contains("[phase");
    }

    /** Ends the turn, and discards if there are too many cards in hand. */
    private static String pass(final String prompt) {
        return hasPriority(prompt) || prompt.contains("Repeat the command") ? "end" : prompt.contains("Choices in hand") && !prompt.contains("[ok") ? firstId(prompt, "Choices in hand") : "ok";
    }

    private static Deck burnDeck() {
        final Deck deck = new Deck("Burn");
        deck.getMain().add("Mountain", 24);
        deck.getMain().add("Raging Goblin", 18);
        deck.getMain().add("Lightning Bolt", 18);
        return deck;
    }

    /** Plays whatever is playable, burns the goldfish and attacks with everything. */
    private static String playBurn(final String prompt) {
        if (prompt.contains("no = Mulligan")) {
            assertTrue(prompt.contains("Hand: "), "no hand shown for the mulligan decision: " + prompt);
            return "ok";
        }
        if (prompt.contains("Pay Mana Cost")) { return "ok"; }
        if (prompt.contains("Other choices:")) { return find(prompt, "Goldfish \\((p\\d+)\\)"); }
        if (prompt.contains("all = Alpha Strike")) { return "all"; }
        // discarding down to seven cards
        if (!prompt.contains("[ok") && prompt.contains("Choices in hand: ")) { return firstId(prompt, "Choices"); }
        final String playable = firstId(prompt, "Playable");
        return playable != null ? playable : prompt.contains("[phase") ? "phase" : "ok";
    }

    @Test(timeOut = 120000)
    public void testBurnsOutGoldfish() {
        final Session session = new Session(burnDeck(), 1, PlayMatchTest::playBurn);

        assertTrue(session.game.isGameOver(), session.output);
        final Player goldfish = session.game.getRegisteredPlayers().stream()
                .filter(p -> p.getName().equals("Goldfish")).findFirst().orElseThrow();
        assertTrue(goldfish.getLife() <= 0, "life " + goldfish.getLife());
        assertTrue(session.output.contains("cast Lightning Bolt targeting [Goldfish]"), session.output);
        assertTrue(session.output.contains("Raging Goblin") && session.output.contains("Combat:"), session.output);
    }

    @Test(timeOut = 120000)
    public void testUndoTakesBackALand() {
        final int[] step = {0};
        final int[] hand = {0, 0};
        new Session(burnDeck(), 1, prompt -> {
            if (!prompt.contains("Playable:") && step[0] == 0) { return burnBot(1).apply(prompt); }
            switch (step[0]++) {
                case 0:
                    hand[0] = Integer.parseInt(find(prompt, "p\\d+(?: Human life 20)? hand (\\d+)"));
                    return find(prompt, "Hand: .*?Mountain \\((\\d+)");
                case 1:
                    assertTrue(prompt.contains("played Mountain"), prompt);
                    return "undo";
                default:
                    hand[1] = Integer.parseInt(find(prompt, "p\\d+(?: Human life 20)? hand (\\d+)"));
                    return "quit";
            }
        });
        assertTrue(hand[0] > 0);
        assertEquals(hand[1], hand[0]);
    }

    @Test(timeOut = 120000)
    public void testBadInputIsExplainedAndQuitEndsTheGame() {
        final String[] answers = {"nonsense", "999999", "p9", "card", "help", "quit"};
        final StringBuilder replies = new StringBuilder();
        final int[] step = {0};
        final Session session = new Session(burnDeck(), 1, prompt -> {
            replies.append(prompt);
            return answers[step[0]++];
        });
        assertTrue(replies.toString().contains("Unknown command: nonsense"));
        assertTrue(replies.toString().contains("No visible card with id 999999"));
        assertTrue(replies.toString().contains("No such player: p9"));
        assertTrue(replies.toString().contains("Usage: card <id>"));
        assertTrue(replies.toString().contains("Turn control:"));
        assertTrue(session.output.endsWith("Quit." + System.lineSeparator()));
        assertFalse(session.game.isGameOver());
    }

    /** One seat of a game with several, answering from the text it was shown itself. */
    private static final class Bot {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final PlayMatch.Seat seat;
        private int read;
        private int answers;

        Bot(final Function<String, String> player) {
            seat = new PlayMatch.Seat(new BufferedReader(new StringReader("")) {
                @Override
                public String readLine() {
                    final String all = bytes.toString();
                    assertTrue(all.endsWith(ConsoleGuiGame.PROMPT), "asked for input without a prompt");
                    assertTrue(++answers < 2000, "the game does not get anywhere");
                    final String news = all.substring(read);
                    read = all.length();
                    return player.apply(news);
                }
            }, new PrintStream(bytes, true));
        }

        String output() { return bytes.toString(); }
    }

    /** Like {@link #playBurn}, against other seats: burns and attacks the first opponent still in the game. */
    private static Function<String, String> burnBot(final int number) {
        return prompt -> {
            if (prompt.contains("Other choices:")) {
                return find(prompt.substring(prompt.indexOf("Other choices:")), "(?:Burn [^" + number + "]|Pets|Attendants) \\((p\\d+)\\)");
            }
            return playBurn(prompt);
        };
    }

    @Test(timeOut = 120000)
    public void testSeatsPlayEachOtherWithoutSeeingHiddenCards() {
        final List<Bot> bots = List.of(new Bot(burnBot(1)), new Bot(burnBot(2)));
        final Game game = PlayMatch.play(List.of(burnDeck(), burnDeck()), GameType.Constructed, 0, bots.stream().map(b -> b.seat).toList(), null);

        assertTrue(game.isGameOver());
        final Pattern hand = Pattern.compile("Hand: (.*)");
        final List<List<String>> hands = bots.stream().map(b -> hand.matcher(b.output()).results().map(m -> m.group(1)).toList()).toList();
        assertFalse(hands.get(0).isEmpty());
        assertFalse(hands.get(1).isEmpty());
        assertTrue(hands.get(0).stream().noneMatch(hands.get(1)::contains), "a seat was shown the hand of the other");
        for (final Bot bot : bots) {
            assertTrue(bot.output().contains("has won"), "not told the result: " + bot.output());
        }
    }

    @Test(timeOut = 120000)
    public void testRecordsTheTableAndTheNotes() throws IOException {
        final Path parent = Files.createTempDirectory("recording");
        final GameRecorder recorder = new GameRecorder(parent.toFile(), List.of(burnDeck()));
        // Whoever wins the coin toss is asked something before drawing a hand. A note gets no new prompt.
        final Bot bot = new Bot(prompt -> prompt.contains("no = Mulligan") ? "note I keep \"this\" hand" : prompt.isEmpty() ? "quit" : "ok");
        PlayMatch.play(List.of(burnDeck()), GameType.Constructed, 1, List.of(bot.seat), recorder);

        final Path file = recorder.getDir().toPath().resolve("game.jsonl");
        final List<JsonObject> lines = Files.readAllLines(file).stream().map(l -> JsonParser.parseString(l).getAsJsonObject()).toList();
        Files.delete(file);
        Files.delete(file.getParent());
        Files.delete(parent);
        assertEquals(lines.get(0).getAsJsonArray("players").size(), 2);
        final int note = IntStream.range(0, lines.size()).filter(i -> lines.get(i).get("type").getAsString().equals("note")).findFirst().orElseThrow();
        assertEquals(lines.get(note).get("text").getAsString(), "I keep \"this\" hand");
        final String player = lines.get(note).get("player").getAsString();
        assertTrue(lines.subList(0, note).stream().filter(l -> l.has("set")).map(l -> l.getAsJsonObject("set"))
                .anyMatch(s -> s.has("Hand" + player) && s.getAsJsonArray("Hand" + player).size() == 7), "the hand is not recorded before the note");
        assertFalse(bot.output().contains("I keep"), "a note is not part of the output");
    }

    @Test(timeOut = 120000)
    public void testGameGoesOnAfterASeatConcedes() {
        final List<Bot> bots = List.of(new Bot(burnBot(1)), new Bot(burnBot(2)),
                new Bot(prompt -> prompt.contains("== T") ? "concede"
                        : prompt.contains("Other choices:") ? find(prompt, "Other choices:.*?\\((p\\d+)\\)") : "ok"));
        final Deck deck = burnDeck();
        final Game game = PlayMatch.play(List.of(deck, deck, deck), GameType.Constructed, 0, bots.stream().map(b -> b.seat).toList(), null);

        assertTrue(game.isGameOver(), String.join("\n#### ", bots.stream().map(Bot::output).toList()));
        assertTrue(bots.get(2).output().contains("You are out of the game"), bots.get(2).output());
        assertTrue(bots.get(2).output().endsWith(ConsoleGuiGame.PROMPT) || bots.get(2).output().contains("has won"), bots.get(2).output());
        final int rounds = (game.getOutcome().getLastTurnNumber() + 2) / 3;
        assertTrue(bots.get(0).output().contains("Game Outcome: Turn " + rounds + System.lineSeparator()), "expected round " + rounds + ": " + bots.get(0).output());
    }

    @Test(timeOut = 120000)
    public void testGroupsAndRangesOfTokens() {
        final Deck deck = new Deck("Tokens");
        deck.getMain().add("Plains", 30);
        deck.getMain().add("Raise the Alarm", 30);
        final String[] range = {null};
        final Session session = new Session(deck, 1, prompt -> {
            if (prompt.contains("all = Alpha Strike")) {
                final String group = find(prompt, "2x Soldier Token \\((\\d+-\\d+)\\)");
                if (group == null) { return "ok"; }
                if (range[0] == null) {
                    range[0] = group;
                    return group;
                }
            }
            if (range[0] != null) {
                assertTrue(prompt.contains("Attacking Goldfish: 2x Soldier Token (" + range[0] + ")"), prompt);
                return "quit";
            }
            return playBurn(prompt);
        });
        assertTrue(range[0] != null, session.output);
    }

    @Test(timeOut = 120000)
    public void testStandingAnswerIsNotAskedAgain() {
        final Deck deck = new Deck("Optional");
        deck.getMain().add("Plains", 30);
        deck.getMain().add("Soul's Attendant", 30);
        final Set<String> questions = new HashSet<>();
        final Session session = new Session(deck, 1, prompt -> {
            final String question = find(prompt, "(Use triggered ability of Soul's Attendant \\(\\d+\\)\\?)");
            if (question != null) {
                assertTrue(questions.add(question), "asked again: " + question);
                return "ok always";
            }
            return playBurn(prompt);
        });
        assertFalse(questions.isEmpty(), session.output);
        // More life gained than questions answered: the rest was answered without asking
        final long gains = Pattern.compile("Human (\\d+) > (\\d+)").matcher(session.output).results()
                .mapToLong(m -> Long.parseLong(m.group(2)) - Long.parseLong(m.group(1))).sum();
        assertTrue(gains > questions.size(), gains + " gains, " + questions.size() + " questions");
    }

    @Test(timeOut = 120000)
    public void testAskedBeforeLosingACreatureThatCanBeSacrificed() {
        final Deck pets = new Deck("Pets");
        pets.getMain().add("Swamp", 30);
        pets.getMain().add("Blood Pet", 30);
        final List<Bot> bots = List.of(new Bot(burnBot(1)), new Bot(prompt -> prompt.contains(" Burn, ")
                && prompt.contains("Stack: ") && !prompt.contains("Playable: ") ? "quit" : burnBot(2).apply(prompt)));
        final Game game = PlayMatch.play(List.of(burnDeck(), pets), GameType.Constructed, 0, bots.stream().map(b -> b.seat).toList(), null);
        assertFalse(game.isGameOver(), "never asked to respond: " + bots.get(1).output());
    }

    @Test(timeOut = 120000)
    public void testResolveAndNextPassUntilThereIsSomethingToDecide() {
        final Deck deck = new Deck("Attendants");
        deck.getMain().add("Plains", 30);
        deck.getMain().add("Soul's Attendant", 30);
        final List<String> afterResolve = new ArrayList<>(), afterNext = new ArrayList<>();
        final String[] last = {""};
        new Session(deck, 1, prompt -> {
            if (last[0].equals("resolve")) { afterResolve.add(prompt); }
            if (last[0].equals("next")) { afterNext.add(prompt); }
            if (afterNext.size() == 3) { return "quit"; }
            final String playable = firstId(prompt, "Playable");
            last[0] = prompt.contains("ability of Soul's Attendant") ? "ok always"
                    : !hasPriority(prompt) ? "ok"
                    : prompt.contains("Stack: ") ? "resolve"
                    : playable != null ? playable : "next";
            return last[0];
        });
        assertFalse(afterResolve.isEmpty());
        assertTrue(afterResolve.stream().noneMatch(p -> p.contains("Stack: ")), afterResolve.toString());
        assertTrue(afterNext.stream().allMatch(p -> p.contains(" Human, main1") && p.contains(" Human life ")), afterNext.toString());
    }

    @Test(timeOut = 120000)
    public void testEndPassesTriggersButNotSpells() {
        final Deck pets = new Deck("Attendants");
        pets.getMain().add("Plains", 30);
        pets.getMain().add("Soul's Attendant", 30);
        final Deck bolts = new Deck("Bolts"); // always something to answer with
        bolts.getMain().add("Mountain", 30);
        bolts.getMain().add("Lightning Bolt", 30);
        final List<String> afterEnd = new ArrayList<>();
        final String[] last = {""};
        final int[] triggers = {0};
        final Bot holdsBolts = new Bot(prompt -> {
            if (last[0].equals("end") && prompt.contains("Stack: ")) { afterEnd.add(prompt); }
            triggers[0] += prompt.split("triggered Soul's Attendant", -1).length - 1;
            if (triggers[0] > 5) { return "quit"; }
            final String land = find(prompt, "Hand: [^\\n]*Mountain \\((\\d+)");
            last[0] = prompt.contains("Repeat the command") ? "end"
                    : !hasPriority(prompt) ? burnBot(1).apply(prompt)
                    : land != null ? land : "end";
            return last[0];
        });
        final Bot attendants = new Bot(prompt -> prompt.contains("ability of Soul's Attendant") ? "ok always"
                : prompt.contains("all = Alpha Strike") ? "ok" : burnBot(2).apply(prompt));
        PlayMatch.play(List.of(bolts, pets), GameType.Constructed, 0, List.of(holdsBolts.seat, attendants.seat), null);

        assertTrue(triggers[0] > 5, holdsBolts.output());
        assertFalse(afterEnd.isEmpty(), "not asked about a spell: " + holdsBolts.output());
        assertTrue(afterEnd.stream().allMatch(p -> p.contains("Stack: Soul's Attendant")), afterEnd.toString());
    }

    @Test(timeOut = 120000)
    public void testEndInUpkeepDoesNotSkipTheTurn() {
        final List<String> prompts = new ArrayList<>();
        new Session(burnDeck(), 1, prompt -> {
            prompts.add(prompt);
            if (prompts.size() == 1) { return "stop upkeep"; }
            if (prompts.size() > 60) { return "quit"; }
            if (prompt.contains("Human, upkeep")) { return "end"; }
            return hasPriority(prompt) ? "next" : burnBot(1).apply(prompt);
        });
        final int upkeep = prompts.indexOf(prompts.stream().filter(p -> p.contains("Human, upkeep")).findFirst().orElseThrow());
        assertTrue(prompts.get(upkeep + 1).contains("Human, main1"), prompts.get(upkeep + 1));
    }

    @Test(timeOut = 120000)
    public void testNoChoosesNone() {
        final Deck deck = new Deck("Scry");
        deck.getMain().add("Island", 30);
        deck.getMain().add("Preordain", 30);
        final List<String> prompts = new ArrayList<>();
        new Session(deck, 1, prompt -> {
            if (!prompts.isEmpty() || prompt.contains("no = none")) {
                prompts.add(prompt);
                return List.of("ok", "no", "quit").get(prompts.size() - 1);
            }
            final String land = find(prompt, "Hand: [^\\n]*Island \\((\\d+)");
            final String preordain = firstId(prompt, "Playable");
            if (prompt.contains("[phase") && land != null) { return land; }
            return prompt.contains("[phase") && prompt.contains("played Island") && preordain != null ? "cast " + preordain : pass(prompt);
        });
        assertEquals(prompts.size(), 3);
        assertTrue(prompts.get(1).contains("no for none"), prompts.get(1));
        assertTrue(prompts.get(2).contains("[choose 2, "), prompts.get(2)); // both stay on top, in which order?
    }

    @Test(timeOut = 120000)
    public void testNoDoesNotEndTheTurn() {
        final List<String> prompts = new ArrayList<>();
        new Session(burnDeck(), 1, prompt -> {
            if (!prompts.isEmpty() || prompt.contains("[phase")) { prompts.add(prompt); }
            return switch (prompts.size()) {
                case 0 -> "ok";
                case 1 -> "no";
                case 2 -> "phase";
                default -> "quit";
            };
        });
        assertTrue(prompts.get(1).contains("Nothing is being asked yet"), prompts.get(1));
        assertTrue(prompts.get(2).contains("Human, main2"), prompts.get(2));
    }

    @Test(timeOut = 120000)
    public void testOkDoesNotLeaveTheMainPhase() {
        final List<String> prompts = new ArrayList<>();
        new Session(burnDeck(), 1, prompt -> {
            if (!prompts.isEmpty() || prompt.contains("[phase")) { prompts.add(prompt); }
            return switch (prompts.size()) {
                case 0, 1 -> "ok";
                case 2 -> "phase";
                default -> "quit";
            };
        });
        assertTrue(prompts.get(1).contains("Nothing to resolve"), prompts.get(1));
        assertTrue(prompts.get(2).contains("Human, main2"), prompts.get(2));
    }

    @Test(timeOut = 120000)
    public void testCastTargetsPaysAndResolves() {
        final List<String> prompts = new ArrayList<>();
        final String[] bolt = {null};
        new Session(burnDeck(), 1, prompt -> {
            if (!prompts.isEmpty()) {
                prompts.add(prompt);
                return "quit";
            }
            final String land = find(prompt, "Hand: [^\\n]*Mountain \\((\\d+)");
            if (prompt.contains("[phase") && land != null) {
                bolt[0] = find(prompt, "Hand: [^\\n]*Lightning Bolt \\((\\d+)");
                return land;
            }
            if (prompt.contains("played Mountain") && prompt.contains("[phase") && bolt[0] != null) {
                prompts.add(prompt);
                return "cast " + bolt[0] + " p1 p0";
            }
            return pass(prompt);
        });
        assertEquals(prompts.size(), 2);
        assertTrue(prompts.get(1).contains("cast Lightning Bolt targeting") && prompts.get(1).contains(" 20 > 17"), prompts.get(1));
        assertTrue(prompts.get(1).contains("Not needed: p0"), prompts.get(1));
        assertFalse(prompts.get(1).contains("Pay Mana Cost"), prompts.get(1));
    }

    @Test(timeOut = 120000)
    public void testCastPaysWithTheColorThatIsNeeded() {
        final Deck deck = new Deck("Duals");
        deck.getMain().add("Tropical Island", 24);
        deck.getMain().add("Llanowar Elves", 18);
        deck.getMain().add("Flying Men", 18);
        final Set<String> cast = new HashSet<>();
        final List<String> bad = new ArrayList<>();
        final String[] tried = {null, null};
        new Session(deck, 1, prompt -> {
            if (tried[0] != null) {
                if (prompt.contains("Resolve: " + tried[0])) { cast.add(tried[0]); } else { bad.add(prompt); }
                tried[0] = null;
            }
            if (cast.size() == 2 || !bad.isEmpty()) { return "quit"; }
            if (prompt.contains("[phase") && prompt.contains("Hand: ")) {
                tried[1] = prompt;
                final String land = find(prompt, "Hand: [^\\n]*Tropical Island \\((\\d+)");
                return land != null ? land : "end";
            }
            if (prompt.contains("played Tropical Island") && prompt.contains("[phase")) {
                for (final String name : List.of("Llanowar Elves", "Flying Men")) {
                    final String id = find(tried[1], "Hand: [^\\n]*" + name + " \\((\\d+)");
                    if (id != null && !cast.contains(name)) {
                        tried[0] = name;
                        return "cast " + id + " pay " + find(prompt, "played Tropical Island \\((\\d+)");
                    }
                }
            }
            return pass(prompt);
        });
        assertTrue(bad.isEmpty(), bad.toString());
        assertEquals(cast.size(), 2);
    }

    @Test(timeOut = 120000)
    public void testHoldLeavesTheSpellOnTheStack() {
        final List<String> prompts = new ArrayList<>();
        final String[] bolt = {null};
        new Session(burnDeck(), 1, prompt -> {
            if (!prompts.isEmpty()) {
                prompts.add(prompt);
                return prompts.size() == 2 ? "ok" : "quit";
            }
            if (prompt.contains("[phase") && prompt.contains("Hand: ")) {
                bolt[0] = find(prompt, "Hand: [^\\n]*Lightning Bolt \\((\\d+)");
                final String land = find(prompt, "Hand: [^\\n]*Mountain \\((\\d+)");
                return land != null ? land : "end";
            }
            if (prompt.contains("played Mountain") && prompt.contains("[phase") && bolt[0] != null) {
                prompts.add(prompt);
                return "cast " + bolt[0] + " p1 hold";
            }
            return pass(prompt);
        });
        assertEquals(prompts.size(), 3);
        assertTrue(prompts.get(1).contains("Stack: ") && !prompts.get(1).contains("Resolve: "), prompts.get(1));
        assertTrue(prompts.get(2).contains(" 20 > 17"), prompts.get(2));
    }

    @Test(timeOut = 120000)
    public void testHoldAtAQuestionStopsBeforeTheNextTrigger() {
        final Deck deck = new Deck("Attendants");
        deck.getMain().add("Plains", 30);
        deck.getMain().add("Soul's Attendant", 30);
        final List<String> replies = new ArrayList<>();
        final List<String> seen = new ArrayList<>();
        final boolean[] holding = {false}, two = {false};
        new Session(deck, 1, prompt -> {
            seen.add(prompt);
            if (holding[0]) {
                replies.add(prompt);
                return replies.size() == 1 ? "then ok" : "quit";
            }
            two[0] |= prompt.contains("triggered Soul's Attendant (2x)");
            // The first of two triggers: the other one is still on the stack
            if (prompt.contains("ability of Soul's Attendant") && two[0]) {
                holding[0] = true;
                return "hold";
            }
            if (prompt.contains("ability of Soul's Attendant")) { return "ok"; }
            if (hasPriority(prompt) && prompt.contains("tack: ")) { return "resolve"; }
            return playBurn(prompt);
        });
        assertEquals(replies.size(), 2, seen.toString());
        assertTrue(hasPriority(replies.get(1)) && replies.get(1).contains("tack: "), replies.toString());
    }

    @Test(timeOut = 120000)
    public void testUndoWhilePayingCancelsTheSpell() {
        final Deck deck = new Deck("Bears");
        deck.getMain().add("Forest", 30);
        deck.getMain().add("Grizzly Bears", 30);
        final List<String> steps = new ArrayList<>();
        final List<String> lands = new ArrayList<>();
        final String[] bear = {null};
        new Session(deck, 1, prompt -> {
            if (!steps.isEmpty()) {
                steps.add(prompt);
                return List.of("", lands.get(0), "undo", "cast " + bear[0] + " pay " + lands.get(0) + "," + lands.get(1), "quit").get(steps.size() - 1);
            }
            if (prompt.contains("[phase") && prompt.contains("Hand: ")) {
                bear[0] = find(prompt, "Hand: [^\\n]*Grizzly Bears \\((\\d+)");
                final String land = find(prompt, "Hand: [^\\n]*Forest \\((\\d+)");
                if (land == null) { return "end"; }
                lands.add(land);
                return land;
            }
            if (prompt.contains("played Forest") && lands.size() >= 2 && bear[0] != null) {
                steps.add(prompt);
                return bear[0];
            }
            return pass(prompt);
        });
        assertEquals(steps.size(), 5, steps.toString());
        assertTrue(steps.get(2).contains("Pay Mana Cost"), steps.get(2));
        assertTrue(steps.get(3).contains("Taken back.") && hasPriority(steps.get(3)), steps.get(3));
        assertTrue(steps.get(4).contains("Resolve: Grizzly Bears"), steps.get(4));
    }

    @Test
    public void testManyEqualCardsAreNotAllNumbered() {
        final Set<Integer> ids = new TreeSet<>();
        for (int i = 0; i < 236; i++) { ids.add(894 + 2 * i); }
        assertEquals(ConsoleGuiGame.shortRanges(ids), "894 896 898 ... 1364");
        assertEquals(ConsoleGuiGame.shortRanges(new TreeSet<>(List.of(12, 13, 14, 20))), "12-14 20");
    }

    @Test(timeOut = 120000)
    public void testUndoTakesBackAResolvedSpellWithSeveralSeats() {
        final List<String> steps = new ArrayList<>();
        final String[] goblin = {null};
        final Bot caster = new Bot(prompt -> {
            if (!steps.isEmpty()) {
                steps.add(prompt);
                return steps.size() == 2 ? "undo" : "quit";
            }
            if (prompt.contains("[phase") && prompt.contains("Hand: ")) {
                goblin[0] = find(prompt, "Hand: [^\\n]*Raging Goblin \\((\\d+)");
                final String land = find(prompt, "Hand: [^\\n]*Mountain \\((\\d+)");
                return land != null ? land : "end";
            }
            if (prompt.contains("played Mountain") && prompt.contains("[phase") && goblin[0] != null) {
                steps.add(prompt);
                return "cast " + goblin[0];
            }
            return pass(prompt);
        });
        // Never has anything to respond with, so is never asked
        final Deck lands = new Deck("Lands");
        lands.getMain().add("Mountain", 60);
        PlayMatch.play(List.of(burnDeck(), lands), GameType.Constructed, 0,
                List.of(caster.seat, new Bot(PlayMatchTest::pass).seat), null);

        assertEquals(steps.size(), 3, caster.output());
        assertTrue(steps.get(1).contains("Resolve: Raging Goblin"), steps.get(1));
        assertTrue(steps.get(2).contains("Taken back.") && steps.get(2).contains("Hand gains: ")
                && steps.get(2).contains("(" + goblin[0] + ")"), steps.get(2));
    }

    @Test(timeOut = 120000)
    public void testNextStopsInTheUpkeepOrBeforeTheTurnIfToldTo() {
        final List<String> prompts = new ArrayList<>();
        new Session(burnDeck(), 1, prompt -> {
            if (prompts.isEmpty() && !prompt.contains("[phase")) { return "ok"; }
            prompts.add(prompt);
            return List.of(prompts.size() > 1 ? "" : find(prompt, "Hand: [^\\n]*Mountain \\((\\d+)"), "next end", "next upkeep", "ok", "quit").get(prompts.size() - 1);
        });
        assertTrue(prompts.get(2).contains("Goldfish, end of turn"), prompts.get(2));
        assertTrue(prompts.get(3).contains("Human, upkeep"), prompts.get(3));
        assertTrue(prompts.get(4).contains("Human, main1"), prompts.get(4));
    }

    @Test(timeOut = 120000)
    public void testChainedOkDoesNotAnswerANewQuestion() {
        final Deck deck = new Deck("Attendants");
        deck.getMain().add("Plains", 30);
        deck.getMain().add("Soul's Attendant", 30);
        final List<String> replies = new ArrayList<>();
        final int[] questions = {0};
        new Session(deck, 1, prompt -> {
            if (!replies.isEmpty() && replies.size() < 2) { replies.add(prompt); }
            if (prompt.contains("ability of Soul's Attendant")) {
                if (questions[0]++ == 0) {
                    replies.add("asked");
                    return "then ok";
                }
                return "quit";
            }
            return prompt.contains("This is a new question") ? "ok" : hasPriority(prompt) && prompt.contains("Stack: ") ? "resolve" : playBurn(prompt);
        });
        assertEquals(replies.size(), 2);
        assertTrue(replies.get(1).contains("! This is a new question"), replies.get(1));
        assertEquals(questions[0], 2, "answering it once should be enough to see the next one");
    }

    @Test(timeOut = 120000)
    public void testShowsOnlyWhatChanged() {
        final List<String> prompts = new ArrayList<>();
        new Session(burnDeck(), 1, prompt -> {
            if (prompts.isEmpty() && !prompt.contains("[phase")) { return "ok"; }
            prompts.add(prompt);
            return prompts.size() == 1 ? find(prompt, "Hand: .*?Mountain \\((\\d+)") : "quit";
        });
        final String before = prompts.get(0), after = prompts.get(1);
        final String land = find(before, "Hand: .*?Mountain \\((\\d+)");
        assertTrue(before.contains("== T") && before.contains("Goldfish life 20"), before);
        assertTrue(after.contains("Hand loses " + land + System.lineSeparator()), after);
        assertFalse(after.contains("== T") || after.contains("Goldfish") || after.contains("Hand: ") || after.contains("life"), after);
    }

    @Test(timeOut = 120000)
    public void testSkippingAnUnusedTurnHasToBeConfirmed() {
        final List<String> prompts = new ArrayList<>();
        new Session(burnDeck(), 1, prompt -> {
            if (!prompts.isEmpty() || prompt.contains("Playable:")) { prompts.add(prompt); }
            if (prompts.isEmpty()) { return "ok"; }
            return prompts.size() < 3 ? "end" : "quit";
        });
        assertTrue(prompts.get(1).contains("Repeat the command to skip it"), prompts.get(1));
        assertTrue(prompts.get(2).contains("- T") || prompts.get(2).contains("cleanup"), prompts.get(2));
    }
}
