package forge.view;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;

import com.google.common.collect.Lists;

import forge.LobbyPlayer;
import forge.card.MagicColor;
import forge.card.mana.ManaAtom;
import forge.deck.CardPool;
import forge.game.GameEntityView;
import forge.game.GameLogEntry;
import forge.game.GameLogEntryType;
import forge.game.GameView;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.card.CardView.CardStateView;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.combat.CombatView;
import forge.game.cost.CostSacrifice;
import forge.game.phase.PhaseType;
import forge.game.player.DelayedReveal;
import forge.game.player.IHasIcon;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityView;
import forge.game.spellability.StackItemView;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.AbstractGuiGame;
import forge.gamemodes.match.input.Input;
import forge.gamemodes.match.input.InputAttack;
import forge.gamemodes.match.input.InputBlock;
import forge.gamemodes.match.input.InputConfirm;
import forge.gamemodes.match.input.InputPassPriority;
import forge.gui.GuiBase;
import forge.item.PaperCard;
import forge.localinstance.skin.FSkinProp;
import forge.player.PlayerControllerHuman;
import forge.trackable.TrackableCollection;
import forge.trackable.TrackableObject;
import forge.util.FSerializableFunction;
import forge.util.ITriggerEvent;
import forge.util.Localizer;
import forge.util.ThreadUtil;

/**
 * Plays a match over plain text, for people and for programs driving Forge through a pipe.
 *
 * Every request for input ends in {@link #PROMPT} without a line break, so whoever is on the other
 * side knows when it is their turn. Must be used with {@link GuiConsole}, which runs everything on
 * the game thread.
 */
public class ConsoleGuiGame extends AbstractGuiGame {
    public static final String PROMPT = "forge> ";
    /** Starts a line with what the player is thinking, which is only for the recording. */
    static final String NOTE = "note ";

    /** Thrown to unwind the game thread when the player quits. An Error, so that nothing in the engine swallows it. */
    static final class QuitException extends Error {
        private static final long serialVersionUID = 1L;
        QuitException() { super("quit", null, false, false); }
    }

    /** Lists longer than this are cut off; the rest is reached by typing part of a name. */
    private static final int MAX_LISTED = 40;
    private static final Set<GameLogEntryType> HIDDEN_LOG_TYPES = EnumSet.of(GameLogEntryType.PHASE, GameLogEntryType.MANA);
    private static final Set<GameLogEntryType> UNIMPORTANT_LOG_TYPES = EnumSet.of(GameLogEntryType.EFFECT_REPLACED, GameLogEntryType.PLAYER_CONTROL);
    private static final Pattern LIFE_CHANGE = Pattern.compile("(?:Life: )?(.*) (-?\\d+) > (-?\\d+)");
    /** What the engine adds to rules text, like [Zone Changer: Zombie Token (428)]. */
    private static final Pattern CAUSE = Pattern.compile("\\s*\\[[A-Z][A-Za-z ]+: [^\\]]*\\]$");
    private static final Pattern TARGETS = Pattern.compile("\\s*\\(Targeting: \\[*(.*?)\\]*\\)(?=\\s*(?:\\[|$))");
    /** The same name several times in a row, like Dualcaster Mage (3), Dualcaster Mage (4) and Dualcaster Mage (5). */
    private static final Pattern SAME_NAMES = Pattern.compile("(\\S[^()]*?) \\(\\d+\\)(?:(?:, | and )\\1 \\(\\d+\\))+");
    private static final Pattern CARD_ID = Pattern.compile(" ?\\((\\d+)\\)");
    /** Rules text that was shown before is cut off after this many characters. */
    private static final int KNOWN_TEXT_LENGTH = 50;

    private static final String HELP = String.join("\n",
            "Answering prompts:",
            "  ok | o               first button (pass priority, confirm, auto-pay mana)",
            "  no | c               second button (cancel, decline)",
            "  ok always | no always  give the same answer whenever this question comes up again; 'always' forgets them",
            "  <id> [<id>...]       click cards by the number in parentheses: play, target, attack, block, tap for mana",
            "  <id>-<id>            click every card in a range, as shown for groups like 3x Soldier Token (12-14)",
            "  p<id> / s<id>        click a player / an item on the stack",
            "  mana <WUBRGC>        pay with floating mana of that color",
            "  all                  attack with everything",
            "Turn control:",
            "  end                  pass until the end of the turn, or until something is cast, activated or targets you;",
            "                       opponents' other triggers are passed until you are asked for priority again",
            "  resolve              pass until the stack is empty, or until an opponent adds a spell or activated ability",
            "  next                 pass until your next turn, or until something targets you or you have to choose",
            "  undo                 take back the last action",
            "  auto                 toggle passing by itself in opponents' turns when nothing is playable",
            "  stop [opp] <phase>   toggle stopping in a phase of your (or opponents') turns; without a phase, list stops",
            "Looking around:",
            "  b                    battlefield, stack and combat",
            "  hand | gy | exile    cards in a zone; gy and exile take p<id>",
            "  card <id>            rules text and details",
            "  log [n]              last n log entries (20)",
            "  concede | quit | help",
            "In numbered lists, answer with the list numbers or a name; an empty line takes the default.");

    private final BufferedReader in;
    private final PrintStream out;

    private String promptMessage = "";
    private CardView promptCard;
    private String okLabel = "", cancelLabel = "";
    private boolean okEnabled, cancelEnabled;
    private int logPrinted;
    /** What was shown last, as only changes are shown again. */
    private final Map<Integer, String> playersPrinted = new HashMap<>();
    private String handPrinted = "";
    private int turnPrinted;
    private final Set<String> knownTexts = new HashSet<>();

    /** Passing until the stack is empty: the items that were on it, or null. */
    private Set<Integer> resolving;
    /** Passing until this player's next turn: the turn it began in, or 0. */
    private int passingSince;
    /** After an end command: the items on the stack that need no answer, or null. */
    private Set<Integer> ending;
    private int endingSince;
    /** The last own turn in which the player did something, or confirmed that they want to skip it. */
    private int turnUsed;
    /** The cards shown last, and in which turn, as a loop shows the same ones over and over. */
    private String shownLast = "";

    /** All seats played through a console in this game, including this one. */
    private List<ConsoleGuiGame> seats = List.of(this);
    private GameRecorder recorder;
    private boolean autoPass;
    private boolean lossAnnounced;
    /** Yes/no questions that are not asked anymore, with their answer. */
    private final Map<String, Boolean> standingAnswers = new HashMap<>();

    private final Set<PhaseType> myStops = EnumSet.of(PhaseType.MAIN1, PhaseType.MAIN2);
    private final Set<PhaseType> opponentStops;

    /** @param stopOnOpponentTurns whether to offer priority in opponents' turns even when the stack is empty. */
    public ConsoleGuiGame(final BufferedReader in, final PrintStream out, final boolean stopOnOpponentTurns) {
        this.in = in;
        this.out = out;
        opponentStops = stopOnOpponentTurns
                ? EnumSet.of(PhaseType.COMBAT_DECLARE_ATTACKERS, PhaseType.END_OF_TURN)
                : EnumSet.noneOf(PhaseType.class);
    }

    /** With several seats every pass waits for somebody else's answer, so pointless ones are skipped by default. */
    void setSeats(final List<ConsoleGuiGame> seats) {
        this.seats = seats;
        autoPass = seats.size() > 1;
    }

    /** The recorder of the game, shared by all seats, or null. */
    void setRecorder(final GameRecorder recorder) {
        this.recorder = recorder;
    }

    // ---- input loop ----

    /** Takes the player's commands on the waiting game thread until one of them completes the input. */
    @Override
    public void awaitInput(final CountDownLatch done) {
        if (GuiBase.getInterface() instanceof GuiConsole console) {
            console.setGui(this); // dialogs opened outside a match UI belong to whoever is acting
        }
        seats.forEach(ConsoleGuiGame::announceLoss);
        boolean show = true;
        while (done.getCount() > 0) {
            if (answerWithoutAsking()) {
                show = true;
                continue;
            }
            if (show) {
                printPrompt();
            }
            final String line = readLine();
            show = false;
            if (!line.isEmpty()) {
                try {
                    final int turn = getGameView().getTurn();
                    final boolean inMyTurn = isLocalPlayer(getGameView().getPlayerTurn()) && !beforeMyMainPhase();
                    show = execute(line, done);
                    if (show && inMyTurn) { turnUsed = turn; }
                } catch (final IllegalArgumentException e) {
                    out.println(e.getMessage());
                }
            }
        }
    }

    private boolean answerWithoutAsking() {
        final PlayerControllerHuman controller = controller();
        final Input input = controller.getInputQueue().getInput();
        if (input instanceof InputConfirm && standingAnswers.containsKey(question())) {
            if (standingAnswers.get(question())) {
                controller.selectButtonOk();
            } else {
                controller.selectButtonCancel();
            }
            return true;
        }
        if (input instanceof InputPassPriority priority && keepPassing()) {
            priority.passPriority();
            return true;
        }
        if (autoPass && input instanceof InputPassPriority && !isLocalPlayer(getGameView().getPlayerTurn())
                && !getSelection().actionable().iterator().hasNext()
                && (getGameView().getStack().isEmpty() || !canSacrificeForMana(controller.getPlayer()))) {
            controller.selectButtonOk();
            return true;
        }
        return false;
    }

    /** Whether a resolve or next command is still going on. */
    private boolean keepPassing() {
        final Iterable<StackItemView> stack = getGameView().getStack();
        if (resolving != null) {
            boolean empty = true;
            for (final StackItemView item : stack) {
                empty = false;
                if (resolving.add(item.getId()) && !item.isTrigger() && !isLocalPlayer(item.getActivatingPlayer())) {
                    resolving = null;
                    return false;
                }
            }
            if (empty) { resolving = null; }
            return !empty;
        }
        if (passingSince > 0) {
            final boolean myNextTurn = getGameView().getTurn() > passingSince && isLocalPlayer(getGameView().getPlayerTurn());
            if (myNextTurn || Lists.newArrayList(stack).stream().anyMatch(this::targetsMe)) {
                passingSince = 0;
            }
        }
        return passingSince > 0 || keepEnding();
    }

    /** Triggers cancel the engine's own passing, but seldom need an answer. */
    private boolean keepEnding() {
        if (ending == null) { return false; }
        final int turn = getGameView().getTurn();
        final boolean myTurn = isLocalPlayer(getGameView().getPlayerTurn());
        boolean pass = myTurn && turn == endingSince;
        if (!myTurn || pass) {
            for (final StackItemView item : getGameView().getStack()) {
                pass = true;
                if (ending.add(item.getId()) && !isLocalPlayer(item.getActivatingPlayer())
                        && (!item.isTrigger() || targetsMe(item))) {
                    pass = false;
                    break;
                }
            }
        }
        if (!pass) { ending = null; }
        return pass;
    }

    private boolean beforeMyMainPhase() {
        return isLocalPlayer(getGameView().getPlayerTurn()) && getGameView().getPhase().isBefore(PhaseType.MAIN1);
    }

    /** Most likely the command was meant for the turn before, so it has to be given twice to skip a whole turn. */
    private void confirmSkippingMyTurn() {
        final int turn = getGameView().getTurn();
        final PlayerView me = getCurrentPlayer();
        if (!isLocalPlayer(getGameView().getPlayerTurn()) || turnUsed == turn
                || !getSelection().actionable().iterator().hasNext()
                && (me.getBattlefield() == null || me.getBattlefield().stream().noneMatch(c -> c.getCurrentState().isCreature()))) {
            return;
        }
        turnUsed = turn;
        throw new IllegalArgumentException("This is your own turn " + turn + " and you have not done anything in it. Repeat the command to skip it.");
    }

    private boolean targetsMe(final StackItemView item) {
        for (StackItemView part = item; part != null; part = part.getSubInstance()) {
            if (!isLocalPlayer(item.getActivatingPlayer())
                    && (part.getTargetPlayers() != null && part.getTargetPlayers().anyMatch(this::isLocalPlayer)
                    || part.getTargetCards() != null && part.getTargetCards().anyMatch(c -> isLocalPlayer(c.getController())))) {
                return true;
            }
        }
        return false;
    }

    /** Mana abilities are not listed as playable, but sacrificing a creature in response is worth being asked for. */
    private static boolean canSacrificeForMana(final Player player) {
        for (final Card card : player.getCardsIn(ZoneType.Battlefield)) {
            for (final SpellAbility mana : card.getManaAbilities()) {
                final CostSacrifice sacrifice = mana.getPayCosts().getCostPartByType(CostSacrifice.class);
                if (sacrifice != null && (card.isCreature() || !sacrifice.payCostFromSource())) {
                    mana.setActivatingPlayer(player);
                    if (mana.canPlay()) { return true; }
                }
            }
        }
        return false;
    }

    /** Tells a player who is out of a game that goes on, as they will not be asked for anything anymore. */
    private void announceLoss() {
        final PlayerView me = getCurrentPlayer();
        if (!lossAnnounced && seats.size() > 1 && me != null && me.getHasLost()) {
            lossAnnounced = true;
            printNewLogEntries();
            out.println("=== You are out of the game. It goes on without you, there is nothing left to do. ===");
            out.print(PROMPT);
            out.flush();
        }
    }

    private String readLine() {
        out.print(PROMPT);
        out.flush();
        try {
            String line = in.readLine();
            // Sent by forge-cli ahead of a command, so there is no new prompt for it
            while (line != null && line.startsWith(NOTE)) {
                if (recorder != null) { recorder.note(getCurrentPlayer(), line.substring(NOTE.length()).trim()); }
                line = in.readLine();
            }
            if (line == null) {
                out.println();
                throw new QuitException();
            }
            return line.trim();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private PlayerControllerHuman controller() {
        return (PlayerControllerHuman) getGameController();
    }

    /** @return whether the prompt may have changed and should be shown again. */
    private boolean execute(final String line, final CountDownLatch done) {
        final String[] args = line.split("\\s+");
        final PlayerControllerHuman controller = controller();
        final Input input = controller.getInputQueue().getInput();
        switch (args[0].toLowerCase()) {
            case "ok": case "o": case "pass":
                rememberAnswer(args, input, true);
                return pressOk(controller, input);
            case "no": case "c": case "cancel":
                require(cancelEnabled, "There is nothing to cancel here.");
                rememberAnswer(args, input, false);
                controller.selectButtonCancel();
                return true;
            case "always":
                standingAnswers.clear();
                out.println("Asking every question again.");
                return false;
            case "auto":
                autoPass = !autoPass;
                out.println("Passing by itself in opponents' turns when nothing is playable: " + (autoPass ? "on" : "off"));
                return false;
            case "end":
                require(input instanceof InputPassPriority, "You can only end the turn when you have priority.");
                if (beforeMyMainPhase()) { // most likely meant for the turn before, so don't skip a whole turn
                    ((InputPassPriority) input).passPriority();
                    return true;
                }
                confirmSkippingMyTurn();
                ending = new HashSet<>();
                getGameView().getStack().forEach(s -> ending.add(s.getId()));
                endingSince = getGameView().getTurn();
                controller.autoPassUntilEndOfTurn();
                ((InputPassPriority) input).passPriority();
                return true;
            case "resolve":
                require(input instanceof InputPassPriority && !getGameView().getStack().isEmpty(), "There is nothing to resolve.");
                resolving = new HashSet<>();
                getGameView().getStack().forEach(s -> resolving.add(s.getId()));
                return true;
            case "next":
                require(input instanceof InputPassPriority, "You can only pass when you have priority.");
                if (beforeMyMainPhase()) {
                    ((InputPassPriority) input).passPriority();
                    return true;
                }
                confirmSkippingMyTurn();
                passingSince = getGameView().getTurn();
                if (isLocalPlayer(getGameView().getPlayerTurn())) {
                    controller.autoPassUntilEndOfTurn();
                }
                ((InputPassPriority) input).passPriority();
                return true;
            case "undo":
                require(controller.tryUndoLastAction(), "Nothing to undo.");
                return true;
            case "all":
                require(input instanceof InputAttack, "You are not declaring attackers.");
                controller.alphaStrike();
                return true;
            case "mana":
                require(args.length == 2, "Usage: mana <WUBRGC>");
                for (final char c : args[1].toUpperCase().toCharArray()) {
                    require("WUBRGC".indexOf(c) >= 0, "Unknown mana color: " + c);
                    controller.useMana(c == 'C' ? (byte) ManaAtom.COLORLESS : MagicColor.fromName(c));
                }
                return true;
            case "stop":
                toggleStop(args);
                return false;
            case "b": case "board":
                printBoard();
                return false;
            case "hand":
                printCards("Hand", getCurrentPlayer().getHand());
                return false;
            case "gy":
                printZone(ZoneType.Graveyard, args);
                return false;
            case "exile":
                printZone(ZoneType.Exile, args);
                return false;
            case "card":
                require(args.length == 2, "Usage: card <id>");
                printDetails(findCard(parseId(args[1])));
                return false;
            case "log":
                printLog(args.length > 1 ? parseId(args[1]) : 20);
                return false;
            case "help": case "?":
                out.println(HELP);
                return false;
            case "concede":
                require(getGameView().getPhase() != null, "You can only concede once the first turn has begun.");
                controller.concede();
                controller.getInputQueue().onGameOver(true); // the others may play on, but this player is done
                return true;
            case "quit":
                throw new QuitException();
            default:
                click(args, controller, input, done);
                return true;
        }
    }

    private void rememberAnswer(final String[] args, final Input input, final boolean answer) {
        if (args.length > 1) {
            require(args.length == 2 && args[1].equalsIgnoreCase("always"), "Usage: ok, no, ok always, no always");
            require(input instanceof InputConfirm, "Only yes/no questions can be answered for good.");
            standingAnswers.put(question(), answer);
        }
    }

    /** The prompt without what caused it this time, so that a question is recognized when it comes up again. */
    private String question() {
        final Localizer localizer = Localizer.getInstance();
        final List<String> causes = List.of(localizer.getMessage("lblTriggeredby") + ":", localizer.getMessage("lblAttacker") + ":");
        return promptMessage.lines().filter(l -> causes.stream().noneMatch(l::startsWith)).collect(Collectors.joining("\n"));
    }

    private boolean pressOk(final PlayerControllerHuman controller, final Input input) {
        require(okEnabled, "That is not possible yet: something has to be chosen first.");
        final Combat combat = controller.getGame().getCombat();
        // The engine reports these from another thread, or just asks again without saying why
        if (input instanceof InputBlock) {
            final String error = CombatUtil.validateBlocks(combat, controller.getPlayer());
            require(error == null, error);
        } else if (input instanceof InputAttack) {
            require(CombatUtil.validateAttackers(combat), "Illegal attack: some creature has to attack, or may not attack like this.");
        }
        controller.selectButtonOk();
        return true;
    }

    /** Replaces ranges of ids by the visible cards in them. */
    private String[] expandRanges(final String[] args) {
        final List<String> expanded = new ArrayList<>();
        for (final String arg : args) {
            if (arg.matches("\\d+-\\d+")) {
                final int from = parseId(arg.substring(0, arg.indexOf('-')));
                final int to = parseId(arg.substring(arg.indexOf('-') + 1));
                final Set<Integer> ids = new TreeSet<>();
                visibleCards().stream().map(CardView::getId).filter(id -> id >= from && id <= to).forEach(ids::add);
                require(!ids.isEmpty(), "No visible cards in " + arg);
                ids.forEach(id -> expanded.add(String.valueOf(id)));
            } else {
                expanded.add(arg);
            }
        }
        return expanded.toArray(new String[0]);
    }

    private void click(final String[] commands, final PlayerControllerHuman controller, final Input input, final CountDownLatch done) {
        final String[] args = expandRanges(commands);
        for (int i = 0; i < args.length; i++) {
            if (done.getCount() == 0 || controller.getInputQueue().getInput() != input) {
                out.println("Ignored, the prompt changed: " + String.join(" ", Arrays.copyOfRange(args, i, args.length)));
                return;
            }
            final String arg = args[i].toLowerCase();
            if (arg.matches("p\\d+")) {
                controller.selectPlayer(findPlayer(arg), null);
            } else if (arg.matches("s\\d+")) {
                final int id = parseId(arg.substring(1));
                final StackItemView item = getGameView().getStack().stream().filter(s -> s.getId() == id).findFirst().orElse(null);
                require(item != null, "No such item on the stack: " + arg);
                controller.selectStackItem(item);
            } else {
                require(arg.matches("\\d+"), "Unknown command: " + args[i] + " (try help)");
                final CardView card = findCard(parseId(arg));
                if (!controller.selectCard(card, null, null)) {
                    out.println("Nothing to do with " + card + " right now, or it was unselected.");
                }
            }
        }
    }

    private static void require(final boolean condition, final String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    private static int parseId(final String s) {
        try {
            return Integer.parseInt(s);
        } catch (final NumberFormatException e) {
            throw new IllegalArgumentException("Not a number: " + s);
        }
    }

    private PlayerView findPlayer(final String arg) {
        return getGameView().getPlayers().stream().filter(p -> arg.equalsIgnoreCase("p" + p.getId())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No such player: " + arg));
    }

    /** The cards the player can see or is being offered, so ids never reveal hidden cards. */
    private List<CardView> visibleCards() {
        final List<CardView> cards = new ArrayList<>(getSelection().cards());
        cards.addAll(getSelection().actionable());
        cards.add(promptCard);
        for (final PlayerView p : getGameView().getPlayers()) {
            cards.addAll(p.getBattlefield());
            for (final ZoneType zone : List.of(ZoneType.Hand, ZoneType.Command, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Library)) {
                p.getCards(zone).stream().filter(this::mayView).forEach(cards::add);
            }
        }
        getGameView().getStack().forEach(s -> cards.add(s.getSourceCard()));
        cards.removeIf(Objects::isNull);
        return cards;
    }

    private CardView findCard(final int id) {
        return visibleCards().stream().filter(c -> c.getId() == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No visible card with id " + id));
    }

    // ---- output ----

    private void printPrompt() {
        printNewLogEntries();
        final GameView game = getGameView();
        final PlayerView me = getCurrentPlayer();
        out.println();
        if (game.getPhase() != null) {
            if (game.getTurn() != turnPrinted && isLocalPlayer(game.getPlayerTurn())) {
                playersPrinted.clear(); // a full overview for every turn of one's own
                handPrinted = "";
            }
            turnPrinted = game.getTurn();
            final StringBuilder status = new StringBuilder("== Turn " + turnPrinted + " (" + game.getPlayerTurn() + ") " + game.getPhase().nameForUi);
            for (final PlayerView p : game.getPlayers()) {
                final String text = describe(p);
                if (!text.equals(playersPrinted.put(p.getId(), text))) {
                    status.append(" | ").append(text);
                }
            }
            out.println(status);
        }
        if (isPriorityPrompt()) {
            printStack(false);
            final String hand = me.getHand() == null ? "" : String.join(", ", describeAll(me.getHand()));
            if (!hand.equals(handPrinted)) {
                handPrinted = hand;
                printCards("Hand", me.getHand());
            }
            final String playable = Lists.newArrayList(getSelection().actionable()).stream().distinct()
                    .map(c -> c.getCurrentState().getName() + " (" + c.getId() + ")").collect(Collectors.joining(", "));
            if (!playable.isEmpty()) {
                out.println("Playable: " + playable);
            }
        } else {
            // Abilities without a description leave a lone dash
            out.println(promptMessage.replaceAll("(?m)^\\s*-\\s*\\R", ""));
            if (game.getPhase() == null) { // mulligans
                printCards("Hand", me.getHand());
            }
            final CombatView combat = game.getCombat();
            if (combat != null) {
                printCombat(combat);
            }
            // The auto-pay plan lists its cards twice
            printCards("Usable", new LinkedHashSet<>(getSelection().actionable()));
            printCards("Choices", getSelection().cards());
            final String targets = getSelection().targets().stream().map(ConsoleGuiGame::label).collect(Collectors.joining(", "));
            if (!targets.isEmpty()) {
                out.println("Other choices: " + targets);
            }
        }
        final List<String> buttons = new ArrayList<>();
        if (okEnabled) { buttons.add("ok = " + (isPriorityPrompt() ? "pass" : okLabel)); }
        if (isPriorityPrompt()) {
            if (!getGameView().getStack().isEmpty()) { buttons.add("resolve"); }
            buttons.add("end");
            buttons.add("next");
            if (controller().canUndoLastAction()) { buttons.add("undo"); }
        } else if (cancelEnabled) {
            buttons.add("no = " + cancelLabel);
        }
        out.println("[" + String.join(", ", buttons) + "]");
    }

    private boolean isPriorityPrompt() {
        return controller().getInputQueue().getInput() instanceof InputPassPriority;
    }

    private static String label(final TrackableObject o) {
        if (o instanceof PlayerView p) { return p + " (p" + p.getId() + ")"; }
        if (o instanceof StackItemView s) { return s + " (s" + s.getId() + ")"; }
        return String.valueOf(o);
    }

    private String describe(final PlayerView p) {
        final StringBuilder sb = new StringBuilder(label(p));
        if (p.getHasLost()) {
            return sb.append(" LOST").toString();
        }
        sb.append(" life ").append(p.getLife()).append(", hand ").append(p.getZoneSize(ZoneType.Hand))
                .append(", library ").append(p.getZoneSize(ZoneType.Library));
        if (p.getCounters() != null && !p.getCounters().isEmpty()) {
            sb.append(", ").append(p.getCounters());
        }
        final StringBuilder mana = new StringBuilder();
        for (final byte color : ManaAtom.MANATYPES) {
            mana.append(StringUtils.repeat(MagicColor.toShortString(color), p.getMana(color)));
        }
        if (mana.length() > 0) {
            sb.append(", mana ").append(mana);
        }
        return sb.toString();
    }

    private String describe(final CardView c) {
        if (!mayView(c)) {
            return c.isFaceDown() || c.getZone() != ZoneType.Battlefield ? "Hidden card (" + c.getId() + ")" : c.toString();
        }
        final CardStateView state = c.getCurrentState();
        final StringBuilder sb = new StringBuilder(state.getName()).append(" (").append(c.getId()).append(')');
        if (c.getZone() == ZoneType.Battlefield) {
            final List<String> notes = new ArrayList<>();
            if (state.isCreature()) { notes.add(state.getPower() + "/" + state.getToughness()); }
            if (state.isPlaneswalker()) { notes.add("loyalty " + state.getLoyalty()); }
            if (c.isTapped()) { notes.add("tapped"); }
            if (state.isCreature() && c.isSick()) { notes.add("summoning sick"); }
            if (c.getDamage() > 0) { notes.add("damage " + c.getDamage()); }
            if (c.isToken()) { notes.add("token"); }
            if (c.isPhasedOut()) { notes.add("phased out"); }
            if (c.getCounters() != null && !c.getCounters().isEmpty()) { notes.add(c.getCounters().toString()); }
            if (c.getEntityAttachedTo() != null) { notes.add("on " + c.getEntityAttachedTo()); }
            if (!notes.isEmpty()) { sb.append(" [").append(String.join(", ", notes)).append(']'); }
        } else {
            if (state.getManaCost() != null && !state.getManaCost().isNoCost()) { sb.append(' ').append(state.getManaCost()); }
            if (c.getZone() != null && c.getZone() != ZoneType.Hand) { sb.append(" <").append(c.getZone()).append('>'); }
        }
        return sb.toString();
    }

    private void printCards(final String title, final Iterable<CardView> cards) {
        final List<CardView> list = cards == null ? List.of() : Lists.newArrayList(cards);
        if (!list.isEmpty()) {
            out.println(title + ": " + String.join(", ", describeAll(list)));
        }
    }

    /** Describes cards that only differ in their id together, like 3x Soldier Token (12-14) [1/1, token]. */
    private List<String> describeAll(final Iterable<CardView> cards) {
        final Map<String, Set<Integer>> groups = new LinkedHashMap<>();
        for (final CardView c : cards) {
            groups.computeIfAbsent(describe(c).replace("(" + c.getId() + ")", "(#)"), k -> new TreeSet<>()).add(c.getId());
        }
        final List<String> result = new ArrayList<>();
        groups.forEach((text, ids) -> result.add((ids.size() > 1 ? ids.size() + "x " : "") + text.replace("(#)", "(" + ranges(ids) + ")")));
        return result;
    }

    private static String ranges(final Set<Integer> sortedIds) {
        final List<String> result = new ArrayList<>();
        Integer from = null, to = null;
        for (final Integer id : sortedIds) {
            if (to != null && id == to + 1) {
                to = id;
                continue;
            }
            if (to != null) { result.add(from.equals(to) ? "" + from : from + "-" + to); }
            from = id;
            to = id;
        }
        result.add(Objects.equals(from, to) ? "" + from : from + "-" + to);
        return String.join(" ", result);
    }

    private void printZone(final ZoneType zone, final String[] args) {
        final PlayerView player = args.length > 1 ? findPlayer(args[1]) : getCurrentPlayer();
        out.println(player + ": " + zone + " (" + player.getZoneSize(zone) + ")");
        describeAll(player.getCards(zone)).forEach(s -> out.println("  " + s));
    }

    private void printBoard() {
        for (final PlayerView p : getGameView().getPlayers()) {
            out.println(describe(p) + ", graveyard " + p.getZoneSize(ZoneType.Graveyard) + ", exile " + p.getZoneSize(ZoneType.Exile));
            // Effects and emblems live in the command zone too, but only commanders are worth a line
            printCards("  Command", p.getCommand().stream().filter(CardView::isCommander).collect(Collectors.toList()));
            printCards("  Lands", p.getBattlefield().stream().filter(c -> isPlainLand(c)).collect(Collectors.toList()));
            describeAll(p.getBattlefield().stream().filter(c -> !isPlainLand(c)).collect(Collectors.toList())).forEach(s -> out.println("  " + s));
        }
        printStack(true);
        if (getGameView().getCombat() != null) {
            printCombat(getGameView().getCombat());
        }
    }

    private static boolean isPlainLand(final CardView c) {
        return c.getCurrentState().isLand() && !c.getCurrentState().isCreature();
    }

    private void printStack(final boolean full) {
        final Map<String, List<String>> items = new LinkedHashMap<>();
        for (final StackItemView item : getGameView().getStack()) {
            final String text = full ? item.toString() : brief(item.toString());
            items.computeIfAbsent(text, k -> new ArrayList<>()).add("s" + item.getId());
        }
        items.forEach((text, ids) -> out.println("Stack: " + (ids.size() > 1 ? ids.size() + "x " : "") + text + " (" + String.join(" ", ids) + ")"));
    }

    /** Rules text is only shown in full the first time. */
    private String brief(final String text) {
        final String rules = TARGETS.matcher(CAUSE.matcher(text).replaceAll("")).replaceAll("").trim();
        final Matcher targets = TARGETS.matcher(text);
        final String shown = knownTexts.add(rules) || rules.length() <= KNOWN_TEXT_LENGTH ? rules : rules.substring(0, KNOWN_TEXT_LENGTH) + "...";
        return targets.find() && !targets.group(1).isEmpty() ? shown + " -> " + targets.group(1) : shown;
    }

    private void printCombat(final CombatView combat) {
        final Map<String, List<CardView>> unblocked = new LinkedHashMap<>();
        for (final CardView attacker : combat.getAttackers()) {
            final String attacking = "Attacking " + combat.getDefender(attacker);
            final Iterable<CardView> blockers = combat.getPlannedBlockers(attacker);
            if (blockers == null || !blockers.iterator().hasNext()) {
                unblocked.computeIfAbsent(attacking, k -> new ArrayList<>()).add(attacker);
            } else {
                out.println(attacking + ": " + describe(attacker) + " blocked by " + String.join(", ", describeAll(blockers)));
            }
        }
        unblocked.forEach(this::printCards);
    }

    private void printDetails(final CardView c) {
        out.println(describe(c));
        if (mayView(c)) {
            out.println(c.getCurrentState().getType());
            out.println(c.getText());
        }
    }

    private List<GameLogEntry> log() {
        return getGameView().getGameLog().getAllEntries().stream()
                .filter(e -> !HIDDEN_LOG_TYPES.contains(e.type())).collect(Collectors.toList());
    }

    private void printNewLogEntries() {
        final List<GameLogEntry> log = log();
        // Undo shortens the log
        printCompactly(log.subList(Math.min(logPrinted, log.size()), log.size()));
        logPrinted = log.size();
    }

    /** Within a turn, sums up the life changes and counts repeated entries instead of listing them. */
    private void printCompactly(final List<GameLogEntry> entries) {
        final Map<String, List<String>> lines = new LinkedHashMap<>();
        final Map<String, String[]> life = new LinkedHashMap<>();
        for (final GameLogEntry e : entries) {
            if (UNIMPORTANT_LOG_TYPES.contains(e.type()) || e.type() == GameLogEntryType.LAND && e.message().contains(" picked {")) {
                continue;
            }
            final Matcher change = LIFE_CHANGE.matcher(e.message());
            if (e.type() == GameLogEntryType.LIFE && change.matches()) {
                life.computeIfAbsent(change.group(1), k -> new String[] {change.group(2), null})[1] = change.group(3);
                continue;
            }
            if (e.type() == GameLogEntryType.TURN) {
                flush(lines, life);
            }
            final String text = switch (e.type()) {
                case STACK_ADD, LAND, ZONE_CHANGE, DISCARD -> e.message();
                case STACK_RESOLVE -> "Resolve: " + brief(e.message());
                default -> e.type().getCaption() + ": " + e.message();
            };
            for (final String line : text.split("\n")) {
                final String shortened = SAME_NAMES.matcher(line).replaceAll(m -> Matcher.quoteReplacement(
                        CARD_ID.matcher(m.group()).results().count() + "x " + m.group(1)));
                lines.computeIfAbsent(CARD_ID.matcher(shortened).replaceAll(""), k -> new ArrayList<>()).add(shortened);
            }
        }
        flush(lines, life);
    }

    private void flush(final Map<String, List<String>> lines, final Map<String, String[]> life) {
        // Entries that only differ in the numbers of the cards are counted together, without the numbers
        lines.forEach((text, same) -> out.println("- " + (same.stream().distinct().count() == 1 ? same.get(0) : text)
                + (same.size() > 1 ? " (" + same.size() + "x)" : "")));
        if (!life.isEmpty()) {
            out.println("- Life: " + life.entrySet().stream().map(l -> l.getKey() + " " + String.join(" > ", l.getValue())).collect(Collectors.joining(", ")));
        }
        lines.clear();
        life.clear();
    }

    private void printLog(final int count) {
        final List<GameLogEntry> log = log();
        log.subList(Math.max(0, log.size() - count), log.size()).forEach(this::printLogEntry);
    }

    private void printLogEntry(final GameLogEntry e) {
        out.println("- " + e.type().getCaption() + ": " + e.message().replace("\n", "\n    "));
    }

    // ---- phase stops ----

    private void toggleStop(final String[] args) {
        if (args.length > 1) {
            final boolean opponents = args[1].equalsIgnoreCase("opp");
            final String name = String.join("_", Arrays.copyOfRange(args, opponents ? 2 : 1, args.length)).toUpperCase();
            require(Arrays.stream(PhaseType.values()).anyMatch(p -> p.name().equals(name)),
                    "Phases: " + Arrays.toString(PhaseType.values()));
            final Set<PhaseType> stops = opponents ? opponentStops : myStops;
            final PhaseType phase = PhaseType.valueOf(name);
            if (!stops.remove(phase)) {
                stops.add(phase);
            }
        }
        out.println("Stopping on your turn: " + myStops + ", on opponents' turns: " + opponentStops);
    }

    @Override
    public boolean isUiSetToSkipPhase(final PlayerView playerTurn, final PhaseType phase) {
        return !(isLocalPlayer(playerTurn) ? myStops : opponentStops).contains(phase);
    }

    // ---- prompts from the engine ----

    @Override
    public void showPromptMessage(final PlayerView playerView, final String message, final CardView card) {
        // Delayed "waiting for..." messages come from timers and would overwrite the actual prompt
        if (ThreadUtil.isGameThread()) {
            promptMessage = message;
            promptCard = card;
        }
    }

    @Override
    public void updateButtons(final PlayerView owner, final String label1, final String label2, final boolean enable1, final boolean enable2, final boolean focus1) {
        if (ThreadUtil.isGameThread()) {
            okLabel = label1;
            cancelLabel = label2;
            okEnabled = enable1;
            cancelEnabled = enable2;
        }
    }

    @Override public void awaitNextInput() { }
    @Override public boolean canPickStackTargets() { return true; }

    @Override
    public void flashIncorrectAction() {
        out.println("That is not a legal choice.");
    }

    @Override
    public void finishGame() {
        printNewLogEntries();
    }

    // ---- dialogs ----

    @Override
    public void message(final String message, final String title) {
        out.println(title + ": " + message);
    }

    @Override
    public void showErrorDialog(final String message, final String title) {
        message(message, title);
    }

    @Override
    public boolean showConfirmDialog(final String message, final String title, final String yesButtonText, final String noButtonText, final boolean defaultYes) {
        return showOptionDialog(message, title, null, List.of(yesButtonText, noButtonText), defaultYes ? 0 : 1) == 0;
    }

    @Override
    public boolean confirm(final CardView c, final String question, final boolean defaultIsYes, final List<String> options) {
        return showOptionDialog(question, c == null ? "" : describe(c), null, options, defaultIsYes ? 0 : 1) == 0;
    }

    @Override
    public int showOptionDialog(final String message, final String title, final FSkinProp icon, final List<String> options, final int defaultOption) {
        final List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) {
            indices.add(i);
        }
        final List<Integer> preset = defaultOption >= 0 && defaultOption < options.size() ? List.of(defaultOption) : List.of();
        return pick(StringUtils.isEmpty(title) ? message : title + "\n" + message, 1, 1, indices, preset, options::get).get(0);
    }

    @Override
    public String showInputDialog(final String message, final String title, final FSkinProp icon, final String initialInput, final List<String> inputOptions, final boolean isNumeric) {
        if (inputOptions != null && !inputOptions.isEmpty()) {
            return pick(title + "\n" + message, 1, 1, inputOptions, inputOptions.contains(initialInput) ? List.of(initialInput) : List.of(), null).get(0);
        }
        printNewLogEntries();
        out.println(title + "\n" + message + (StringUtils.isEmpty(initialInput) ? "" : " [" + initialInput + "]"));
        final String answer = readLine();
        return answer.isEmpty() ? initialInput : answer;
    }

    @Override
    public Integer getInteger(final String message, final int min, final int max, final boolean sortDesc) {
        if (max <= min) {
            return min;
        }
        printNewLogEntries();
        out.println(message + " (" + min + " to " + (max == Integer.MAX_VALUE ? "any number" : max) + ", empty line = cancel)");
        while (true) {
            final String answer = readLine();
            if (answer.isEmpty()) {
                return null;
            }
            try {
                final int value = parseId(answer);
                require(value >= min && value <= max, "Out of range.");
                return value;
            } catch (final IllegalArgumentException e) {
                out.println(e.getMessage());
            }
        }
    }

    @Override
    public Integer getInteger(final String message, final int min, final int max, final int cutoff) {
        return getInteger(message, min, max, false);
    }

    @Override
    public <T> List<T> getChoices(final String message, final int min, final int max, final List<T> choices, final List<T> selected, final FSerializableFunction<T, String> display) {
        if (max < 0) { // nothing to choose, this only shows the items
            final String shown = message + ": " + choices.stream().map(c -> display(c, display)).collect(Collectors.joining(", "));
            if (!shownLast.equals(getGameView().getTurn() + shown)) {
                shownLast = getGameView().getTurn() + shown;
                printNewLogEntries();
                out.println(shown);
            }
            return new ArrayList<>();
        }
        if (choices.isEmpty()) {
            return new ArrayList<>();
        }
        return pick(message, Math.max(0, min), max, choices, selected == null ? List.of() : selected, display);
    }

    @Override
    public <T> OrderResult<T> order(final String title, final String top, final int remainingObjectsMin, final int remainingObjectsMax,
            final List<T> sourceChoices, final List<T> destChoices, final CardView referenceCard, final boolean sideboardingMode, final boolean showRememberCheckbox) {
        final List<T> preset = destChoices == null ? List.of() : destChoices;
        final List<T> all = new ArrayList<>(preset);
        all.addAll(sourceChoices);
        // The engine says how many may stay behind rather than how many to take
        final int min = remainingObjectsMax < 0 ? 0 : Math.max(0, all.size() - remainingObjectsMax);
        final int max = remainingObjectsMin < 0 ? all.size() : all.size() - remainingObjectsMin;
        final boolean orderAll = min == all.size();
        return new OrderResult<>(pick(title + " (in order, " + top + ")", min, max, all, orderAll ? all : preset, null), false);
    }

    private <T> String display(final T choice, final FSerializableFunction<T, String> display) {
        if (display != null) { return display.apply(choice); }
        if (choice instanceof CardView c) {
            // What is offered may be looked at even where the zone is hidden
            return mayView(c) ? describe(c) : c.toString();
        }
        return choice instanceof TrackableObject o ? label(o) : String.valueOf(choice);
    }

    /** Lets the player pick between min and max of the choices, in order. An empty answer takes the preset. */
    private <T> List<T> pick(final String message, final int min, final int max, final List<T> choices, final List<T> preset, final FSerializableFunction<T, String> display) {
        final List<String> names = choices.stream().map(c -> display(c, display)).collect(Collectors.toList());
        printNewLogEntries();
        out.println();
        out.println(message);
        printOptions(names, "");
        final boolean presetValid = preset.size() >= min && preset.size() <= max;
        out.println("[choose " + (min == max ? min : min + " to " + max) + (!presetValid ? ""
                : ", empty line = " + (preset.isEmpty() ? "none" : preset.stream().map(c -> display(c, display)).collect(Collectors.joining(", ")))) + "]");
        while (true) {
            final String answer = readLine();
            if (presetValid && (answer.isEmpty() || answer.equalsIgnoreCase("ok") && !preset.isEmpty())) {
                return new ArrayList<>(preset);
            }
            if (answer.equalsIgnoreCase("quit")) {
                throw new QuitException();
            }
            try {
                final Set<Integer> picked = parsePicks(answer, names);
                if (picked == null) {
                    continue;
                }
                require(picked.size() >= min && picked.size() <= max, "Choose " + (min == max ? min : min + " to " + max) + (max > 1 ? ", all in one command like \"1 2\"." : "."));
                return picked.stream().map(choices::get).collect(Collectors.toCollection(ArrayList::new));
            } catch (final IllegalArgumentException e) {
                out.println(e.getMessage());
            }
        }
    }

    /** @return the picked indices, or null if the answer was a search that has been listed instead. */
    private Set<Integer> parsePicks(final String answer, final List<String> names) {
        final Set<Integer> picked = new LinkedHashSet<>();
        if (!answer.matches("[\\d\\s,]+")) {
            for (int i = 0; i < names.size(); i++) {
                if (names.get(i).equalsIgnoreCase(answer)) {
                    picked.add(i);
                    return picked;
                }
            }
            require(printOptions(names, answer) > 0, "Nothing matches " + answer);
            return null;
        }
        for (final String s : answer.trim().split("[\\s,]+")) {
            final int index = parseId(s) - 1;
            require(index >= 0 && index < names.size(), "Not in the list: " + s);
            require(picked.add(index), "Chosen twice: " + s);
        }
        return picked;
    }

    private int printOptions(final List<String> names, final String filter) {
        int matches = 0;
        for (int i = 0; i < names.size(); i++) {
            if (StringUtils.containsIgnoreCase(names.get(i), filter) && ++matches <= MAX_LISTED) {
                out.println("  " + (i + 1) + ". " + names.get(i).replace("\n", " "));
            }
        }
        if (matches > MAX_LISTED) {
            out.println("  ... and " + (matches - MAX_LISTED) + " more, type part of a name to search");
        }
        return matches;
    }

    @Override
    public SpellAbilityView getAbilityToPlay(final CardView hostCard, final List<SpellAbilityView> abilities, final ITriggerEvent triggerEvent) {
        return abilities.size() == 1 ? abilities.get(0) : oneOrNone("Choose an ability of " + describe(hostCard), abilities);
    }

    @Override
    public Map<CardView, Integer> assignCombatDamage(final CardView attacker, final List<CardView> blockers, final int damage, final GameEntityView defender, final boolean overrideOrder, final boolean maySkip) {
        if (damage <= 0) {
            return Map.of();
        }
        final List<CardView> targets = new ArrayList<>(blockers);
        final List<String> names = blockers.stream().map(b -> describe(b) + ", lethal " + (attacker.getCurrentState().hasDeathtouch() ? 1 : b.getLethalDamage()))
                .collect(Collectors.toCollection(ArrayList::new));
        final boolean mayHitDefender = defender != null;
        if (mayHitDefender) {
            targets.add(null); // the engine's key for the defender
            names.add(String.valueOf(defender));
        }
        // Default: lethal damage in order, the rest to the last one
        final List<Integer> preset = new ArrayList<>();
        int left = damage;
        for (int i = 0; i < targets.size(); i++) {
            final int amount = i == targets.size() - 1 ? left
                    : Math.min(left, attacker.getCurrentState().hasDeathtouch() ? 1 : targets.get(i).getLethalDamage());
            preset.add(amount);
            left -= amount;
        }
        while (true) {
            final List<Integer> amounts = divide("Assign " + damage + " combat damage from " + describe(attacker), names, damage, preset, 0, null);
            if (mayHitDefender && !overrideOrder && amounts.get(blockers.size()) > 0) {
                boolean lethal = true;
                for (int i = 0; i < blockers.size(); i++) {
                    lethal &= amounts.get(i) >= (attacker.getCurrentState().hasDeathtouch() ? 1 : blockers.get(i).getLethalDamage());
                }
                if (!lethal) {
                    out.println("Trample: every blocker needs lethal damage before " + defender + " can be hit.");
                    continue;
                }
            }
            final Map<CardView, Integer> result = new LinkedHashMap<>();
            for (int i = 0; i < targets.size(); i++) {
                result.put(targets.get(i), amounts.get(i));
            }
            return result;
        }
    }

    @Override
    public Map<Object, Integer> assignGenericAmount(final CardView effectSource, final Map<Object, Integer> target, final int amount, final boolean atLeastOne, final String amountLabel) {
        if (amount <= 0) {
            return Map.of();
        }
        final List<Object> targets = new ArrayList<>(target.keySet());
        final List<String> names = targets.stream()
                .map(t -> t instanceof Byte b ? MagicColor.toShortString(b) : display(t, null)).collect(Collectors.toList());
        final List<Integer> limits = targets.stream().map(t -> target.get(t) == null ? amount : target.get(t)).collect(Collectors.toList());
        final int each = atLeastOne ? 1 : 0;
        // Default: everything to the first one that can take it
        final List<Integer> preset = new ArrayList<>();
        int left = amount - each * targets.size();
        for (final int limit : limits) {
            final int extra = Math.max(0, Math.min(left, limit - each));
            preset.add(each + extra);
            left -= extra;
        }
        final List<Integer> amounts = divide("Divide " + amount + " " + amountLabel + " from " + describe(effectSource), names, amount, preset, each, limits);
        final Map<Object, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < targets.size(); i++) {
            result.put(targets.get(i), amounts.get(i));
        }
        return result;
    }

    /** Asks for one amount per name, adding up to total. */
    private List<Integer> divide(final String message, final List<String> names, final int total, final List<Integer> preset, final int each, final List<Integer> limits) {
        printNewLogEntries();
        out.println();
        out.println(message);
        printOptions(names, "");
        out.println("[enter " + names.size() + " amounts adding up to " + total + ", empty line = "
                + preset.stream().map(String::valueOf).collect(Collectors.joining(" ")) + "]");
        while (true) {
            final String answer = readLine();
            if (answer.isEmpty()) {
                return preset;
            }
            try {
                final List<Integer> amounts = Arrays.stream(answer.split("[\\s,]+")).map(ConsoleGuiGame::parseId).collect(Collectors.toList());
                require(amounts.size() == names.size(), "Enter one amount for each of the " + names.size() + ".");
                require(amounts.stream().mapToInt(Integer::intValue).sum() == total, "The amounts have to add up to " + total + ".");
                for (int i = 0; i < amounts.size(); i++) {
                    require(amounts.get(i) >= each && (limits == null || amounts.get(i) <= limits.get(i)), "Not allowed: " + amounts.get(i) + " for " + names.get(i));
                }
                return amounts;
            } catch (final IllegalArgumentException e) {
                out.println(e.getMessage());
            }
        }
    }

    @Override
    public GameEntityView chooseSingleEntityForEffect(final String title, final List<? extends GameEntityView> optionList, final DelayedReveal delayedReveal, final boolean isOptional) {
        reveal(delayedReveal);
        return isOptional ? oneOrNone(title, optionList) : one(title, optionList);
    }

    @Override
    public List<GameEntityView> chooseEntitiesForEffect(final String title, final List<? extends GameEntityView> optionList, final int min, final int max, final DelayedReveal delayedReveal) {
        reveal(delayedReveal);
        return pick(title, min, Math.min(max, optionList.size()), new ArrayList<GameEntityView>(optionList), List.of(), null);
    }

    private void reveal(final DelayedReveal delayedReveal) {
        if (delayedReveal != null && delayedReveal.getZone().contains(ZoneType.Library)) {
            out.println("Searching a library of " + Lists.newArrayList(delayedReveal.getCards()).size() + " cards");
        } else if (delayedReveal != null) {
            reveal(delayedReveal.getMessagePrefix(), Lists.newArrayList(delayedReveal.getCards()));
        }
    }

    /** Only reached with UI_SELECT_FROM_CARD_DISPLAYS, which {@link PlayMatch} turns off. */
    @Override
    public List<CardView> manipulateCardList(final String title, final Iterable<CardView> cards, final Iterable<CardView> manipulable, final ZoneType secondPile) {
        throw new UnsupportedOperationException("Arranging cards within a zone is not supported on the console");
    }

    @Override
    public List<PaperCard> sideboard(final CardPool sideboard, final CardPool main, final String message) {
        return null; // single games only: keep the deck as it is
    }

    // ---- nothing to show on a console ----

    @Override protected void updateCurrentPlayer(final PlayerView player) { }
    @Override
    public void openView(final TrackableCollection<PlayerView> myPlayers) {
        if (recorder != null) { recorder.begin(getGameView()); }
    }
    @Override public void showCombat() { }
    @Override public void alertUser() { }
    @Override public void setPanelSelection(final CardView hostCard) { }
    @Override public void setCard(final CardView card) { }
    @Override public void setPlayerAvatar(final LobbyPlayer player, final IHasIcon ihi) { }
}
