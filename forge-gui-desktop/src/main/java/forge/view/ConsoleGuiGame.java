package forge.view;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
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
import java.util.function.Function;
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
import forge.game.undo.UndoManager;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.AbstractGuiGame;
import forge.gamemodes.match.input.Input;
import forge.gamemodes.match.input.InputAttack;
import forge.gamemodes.match.input.InputBlock;
import forge.gamemodes.match.input.InputConfirm;
import forge.gamemodes.match.input.InputPassPriority;
import forge.gamemodes.match.input.InputPayMana;
import forge.gamemodes.match.input.InputSelectManyBase;
import forge.gamemodes.match.input.InputSelectTargets;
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
    /** Starts the answer to a command that did nothing, so that forge-cli does not send those after it. */
    private static final String REFUSED = "! ";
    /** How many numbers of equal cards are listed at most. */
    private static final int MANY = 10;
    /** Starts a command that was written before the current prompt could be read. */
    private static final String CHAINED = "then ";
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
    /** Rules text that begins with the name of its card, which is enough once the text is known. */
    private static final Pattern NAMED_TEXT = Pattern.compile("([^.:]{1,50}?) - .*");

    private static final String HELP = String.join("\n",
            "Answering prompts:",
            "  ok | o               first button (pass priority, confirm, auto-pay mana)",
            "  phase                leave your main phase; ok does not do that, so that one too many is harmless",
            "  no | c               second button (cancel, decline)",
            "  ok always | no always  give the same answer whenever this question comes up again; 'always' forgets them",
            "  cast <id> [<target>...] [pay <id>...] [hold]  play or activate a card, pay (with these lands first) and resolve it;",
            "                       asks only if there is something to choose, or an opponent responds; with hold it stays on the stack",
            "  hold                 at a question: stop resolving by itself after it, to respond to what is left on the stack",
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
            "  next upkeep          the same, but stop in your upkeep already; next end stops at the end of the turn before yours",
            "  undo                 take back your last command, unless a card was drawn or revealed, the phase has changed,",
            "                       or another player was asked something since",
            "  auto                 toggle passing by itself in opponents' turns when nothing is playable",
            "  stop [opp] <phase>   toggle stopping in a phase of your (or opponents') turns; without a phase, list stops",
            "Looking around:",
            "  b [p<id>]            battlefield, stack and combat; of one player only with p<id>",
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
    private final Map<Integer, Map<String, String>> playersPrinted = new HashMap<>();
    /** The cards in hand by id, or null to list all of them again. */
    private Map<Integer, CardView> handPrinted;
    private int turnPrinted;
    private String phasePrinted = "";
    private final Set<Integer> stackPrinted = new HashSet<>();
    /** The cards offered in this turn, which only need their number from then on. */
    private final Set<Integer> choicesPrinted = new HashSet<>();
    private final Set<String> knownTexts = new HashSet<>();

    /** What is left to do for a cast command. */
    private static final class Casting {
        private final Deque<String> targets = new ArrayDeque<>(), payment = new ArrayDeque<>();
        private final Set<Integer> stackBefore = new HashSet<>();
        /** The input that was answered already. If a payment is still there after that, the player has to help. */
        private Input handled;
        /** Whether to stop once it is on the stack. */
        private boolean hold;
        /** Paid for and on the stack. Targets that are left may be for what it triggers. */
        private boolean resolving;
    }
    /** The cast command that is still going on, or null. */
    private Casting casting;
    /** Passing until the stack is empty: the items that were on it, or null. */
    private Set<Integer> resolving;
    /** Passing until this player's next turn: the turn it began in, or 0. */
    private int passingSince;
    /** Where to stop on the way to that turn: in the own upkeep, at the end of the turn before it, or null. */
    private PhaseType passingTo;
    /** The own turn in which to stop in the upkeep, or 0. */
    private int upkeepTurn;
    /** Whether the current command was sent along with the ones before it. */
    private boolean chained;
    /** Questions that have been answered before, and the prompt in which something was chosen last. */
    private final Set<String> answeredQuestions = new HashSet<>();
    private Input clickedInput;
    /** How long the undo history was before each command, and to which length to go back, or -1. */
    private final Deque<Integer> undoPoints = new ArrayDeque<>();
    private int undoTo = -1;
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
            if (keepCasting(done) || answerWithoutAsking()) {
                show = true;
                continue;
            }
            finishCasting();
            if (show) {
                printPrompt();
            }
            final String line = readLine();
            show = false;
            if (!line.isEmpty()) {
                try {
                    final int turn = getGameView().getTurn();
                    final UndoManager undo = controller().getGame().getUndoManager();
                    final int undoPoint = isPriorityPrompt() && !line.equalsIgnoreCase("undo") ? undo.depth() : -1;
                    final boolean inMyTurn = isLocalPlayer(getGameView().getPlayerTurn()) && !beforeMyMainPhase();
                    show = execute(line, done);
                    if (show && inMyTurn) { turnUsed = turn; }
                    if (show && undoPoint >= 0) { undoPoints.push(undoPoint); }
                } catch (final IllegalArgumentException e) {
                    out.println(REFUSED + e.getMessage());
                }
            }
        }
    }

    /** @return whether the current input was dealt with as part of a cast command. */
    private boolean keepCasting(final CountDownLatch done) {
        if (casting == null) { return false; }
        final PlayerControllerHuman controller = controller();
        final Input input = controller.getInputQueue().getInput();
        try {
            if (input instanceof InputPayMana && !casting.resolving) {
                if (!casting.payment.isEmpty()) {
                    final CardView source = findCard(parseId(casting.payment.poll()));
                    // Paying the rest automatically could now use up something that was meant to be kept
                    require(((InputPayMana) input).payWith(controller.getCard(source)), source + " can't pay for this.");
                    return true;
                }
                if (!okEnabled || casting.handled == input) { return false; }
                casting.handled = input;
                controller.selectButtonOk();
                return true;
            }
            if (input instanceof InputSelectTargets || input instanceof InputSelectManyBase) {
                if (!casting.targets.isEmpty() && isOffered(casting.targets.peek())) {
                    casting.handled = input;
                    click(new String[] {casting.targets.poll()}, controller, input, done);
                    return true;
                }
                if (!okEnabled || casting.handled != input) { return false; }
                controller.selectButtonOk();
                return true;
            }
            if (input instanceof InputPassPriority && !casting.resolving) {
                casting.resolving = true;
                final Set<Integer> stack = new HashSet<>();
                getGameView().getStack().forEach(s -> stack.add(s.getId()));
                if (!casting.hold && !casting.stackBefore.containsAll(stack)) { resolving = stack; }
            }
        } catch (final IllegalArgumentException e) {
            casting = null;
            out.println(REFUSED + e.getMessage());
        }
        return false;
    }

    /** Once everything has resolved, tells which targets were not asked for. */
    private void finishCasting() {
        if (casting != null && casting.resolving && resolving == null) {
            casting.targets.addAll(casting.payment);
            if (!casting.targets.isEmpty()) {
                out.println("Not needed: " + String.join(" ", casting.targets));
            }
            casting = null;
        }
    }

    private boolean isOffered(final String target) {
        return getSelection().cards().stream().anyMatch(c -> target.equals(idOf(c)))
                || getSelection().targets().stream().anyMatch(t -> target.equalsIgnoreCase(idOf(t)));
    }

    /** How a player would name it in a command. */
    private static String idOf(final Object o) {
        if (o instanceof CardView c) { return "" + c.getId(); }
        if (o instanceof PlayerView p) { return "p" + p.getId(); }
        if (o instanceof StackItemView s) { return "s" + s.getId(); }
        return null;
    }

    private void cast(final String[] args, final PlayerControllerHuman controller, final Input input, final CountDownLatch done) {
        require(input instanceof InputPassPriority, "You can only cast when you have priority.");
        require(args.length > 1, "Usage: cast <id> [<target>...] [pay <id>...] [hold]");
        final Casting started = new Casting();
        Deque<String> list = started.targets;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equalsIgnoreCase("pay")) {
                list = started.payment;
            } else if (args[i].equalsIgnoreCase("hold")) {
                started.hold = true;
            } else {
                list.add(args[i]);
            }
        }
        getGameView().getStack().forEach(s -> started.stackBefore.add(s.getId()));
        final CardView card = findCard(parseId(args[1]));
        casting = started;
        if (!controller.selectCard(card, null, null)) {
            casting = null;
            throw new IllegalArgumentException(card + " can't be played or activated now.");
        }
    }

    private boolean answerWithoutAsking() {
        final PlayerControllerHuman controller = controller();
        final Input input = controller.getInputQueue().getInput();
        if (undoTo >= 0) { // a command can be several steps
            if (controller.getGame().getUndoManager().depth() > undoTo && controller.tryUndoLastAction()) { return true; }
            undoTo = -1;
        }
        if ((input instanceof InputConfirm || input instanceof InputPayMana) && standingAnswers.containsKey(question())) {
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
            final boolean lastEnd = passingTo == PhaseType.END_OF_TURN && getGameView().getPhase() == PhaseType.END_OF_TURN && isMyTurnNext();
            if (myNextTurn || lastEnd || Lists.newArrayList(stack).stream().anyMatch(this::targetsMe)) {
                if (myNextTurn && passingTo == PhaseType.UPKEEP) { upkeepTurn = getGameView().getTurn(); }
                passingSince = 0;
                passingTo = null;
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

    private boolean isMyTurnNext() {
        final List<PlayerView> players = getGameView().getPlayers().stream()
                .filter(p -> !p.getHasLost() || p.equals(getGameView().getPlayerTurn())).collect(Collectors.toList());
        return isLocalPlayer(players.get((players.indexOf(getGameView().getPlayerTurn()) + 1) % players.size()));
    }

    private boolean beforeMyMainPhase() {
        return isLocalPlayer(getGameView().getPlayerTurn()) && getGameView().getPhase().isBefore(PhaseType.MAIN1);
    }

    /** Most likely the command was meant for the turn before, so it has to be given twice to skip a whole turn. */
    private boolean confirmSkippingMyTurn() {
        final int turn = getGameView().getTurn();
        final PlayerView me = getCurrentPlayer();
        if (!isLocalPlayer(getGameView().getPlayerTurn()) || turnUsed == turn
                || !getSelection().actionable().iterator().hasNext()
                && (me.getBattlefield() == null || me.getBattlefield().stream().noneMatch(c -> c.getCurrentState().isCreature()))) {
            return true;
        }
        turnUsed = turn;
        out.println("This is your own turn " + turn + " and you have not done anything in it. Repeat the command to skip it.");
        return false;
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
        final UndoManager undo = controller().getGame().getUndoManager();
        undo.setBarrierOnlyWhenAsked(seats.size() > 1);
        if (!undo.isOwner(controller().getPlayer())) { undo.barrier("another player was asked something"); }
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
            chained = line.startsWith(CHAINED);
            line = line.substring(chained ? CHAINED.length() : 0).trim();
            if (!line.equalsIgnoreCase("hold")) { return line; }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        // Possible at every question, as most come up while something resolves
        final boolean first = !chained;
        if (casting != null && !casting.resolving) {
            casting.hold = true;
        } else if (resolving != null) {
            resolving = null;
        } else {
            out.println(REFUSED + "Nothing is being resolved by itself.");
        }
        final String next = readLine();
        if (first) { chained = false; } // the question was there to read
        return next;
    }

    private PlayerControllerHuman controller() {
        return (PlayerControllerHuman) getGameController();
    }

    /** @return whether the prompt may have changed and should be shown again. */
    private boolean execute(final String line, final CountDownLatch done) {
        final String[] args = line.split("[\\s,]+");
        final PlayerControllerHuman controller = controller();
        final Input input = controller.getInputQueue().getInput();
        switch (args[0].toLowerCase()) {
            case "ok": case "o": case "pass":
                rememberAnswer(args, input, true);
                return pressOk(controller, input);
            case "phase":
                require(canLeaveMainPhase(), "You can only leave your own main phase, while the stack is empty.");
                controller.selectButtonOk();
                return true;
            case "no": case "c": case "cancel":
                // The button would end the turn, but this was most likely meant for a question that has not come up yet
                require(!isPriorityPrompt(), "Nothing is being asked yet. ok lets the stack resolve or passes, end ends the turn.");
                require(cancelEnabled, "There is nothing to cancel here.");
                requireKnownQuestion(input);
                require(!isAlphaStrike(), "That would attack with everything, use all for that, or ok to attack with nobody.");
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
                if (!confirmSkippingMyTurn()) { return false; }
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
                require(args.length == 1 || args.length == 2 && List.of("upkeep", "end").contains(args[1].toLowerCase()), "Usage: next, next upkeep, next end");
                if (beforeMyMainPhase()) {
                    ((InputPassPriority) input).passPriority();
                    return true;
                }
                if (!confirmSkippingMyTurn()) { return false; }
                passingSince = getGameView().getTurn();
                passingTo = args.length == 1 ? null : args[1].equalsIgnoreCase("end") ? PhaseType.END_OF_TURN : PhaseType.UPKEEP;
                if (isLocalPlayer(getGameView().getPlayerTurn())) {
                    controller.autoPassUntilEndOfTurn();
                }
                ((InputPassPriority) input).passPriority();
                return true;
            case "cast":
                cast(args, controller, input, done);
                return true;
            case "undo":
                return undo(controller);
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
                printBoard(args.length > 1 ? List.of(findPlayer(args[1])) : getGameView().getPlayers());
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

    private boolean undo(final PlayerControllerHuman controller) {
        if (controller.getInputQueue().getInput() instanceof InputPayMana && cancelEnabled && !controller.getGame().getStack().isResolving()) {
            casting = null;
            undoPoints.poll(); // of the command that began it
            controller.selectButtonCancel();
            out.println("Taken back.");
            return true;
        }
        require(isPriorityPrompt(), "Finish or cancel this first.");
        final UndoManager history = controller.getGame().getUndoManager();
        // Whatever is not shorter was from before the history was cleared
        while (!undoPoints.isEmpty() && undoPoints.peek() >= history.depth()) { undoPoints.pop(); }
        require(!undoPoints.isEmpty() && controller.canUndoLastAction(), "This can't be taken back"
                + (history.whyNot() == null ? "." : ": " + history.whyNot()));
        undoTo = undoPoints.pop();
        out.println("Taken back.");
        return true;
    }

    /** A plain ok or no that was written before the question came up may have been meant for something else. */
    private void requireKnownQuestion(final Input input) {
        if (input instanceof InputConfirm || input instanceof InputSelectManyBase && input != clickedInput) {
            requireKnownQuestion(question());
        }
    }

    private void requireKnownQuestion(final String question) {
        require(!chained || answeredQuestions.contains(question), "This is a new question, answer it after reading it.");
        answeredQuestions.add(question);
    }

    private void rememberAnswer(final String[] args, final Input input, final boolean answer) {
        if (args.length > 1) {
            require(args.length == 2 && args[1].equalsIgnoreCase("always"), "Usage: ok, no, ok always, no always");
            require(input instanceof InputConfirm || !answer && input instanceof InputPayMana, "Only yes/no questions can be answered for good, and payments declined.");
            standingAnswers.put(question(), answer);
        }
    }

    /** The prompt without what caused it this time, so that a question is recognized when it comes up again. */
    private String question() {
        final Localizer localizer = Localizer.getInstance();
        final List<String> causes = List.of(localizer.getMessage("lblTriggeredby") + ":", localizer.getMessage("lblAttacker") + ":");
        return promptMessage.lines().filter(l -> causes.stream().noneMatch(l::startsWith)).map(l -> CARD_ID.matcher(l).replaceAll("")).collect(Collectors.joining("\n"));
    }

    private boolean pressOk(final PlayerControllerHuman controller, final Input input) {
        requireKnownQuestion(input);
        require(okEnabled, "That is not possible yet: something has to be chosen first.");
        require(!canLeaveMainPhase(), "Nothing to resolve. Use phase to leave this main phase, or end or next.");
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
        clickedInput = input;
        for (int i = 0; i < args.length; i++) {
            if (done.getCount() == 0 || controller.getInputQueue().getInput() != input) {
                out.println(REFUSED + "Ignored, the prompt changed: " + String.join(" ", Arrays.copyOfRange(args, i, args.length)));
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
                    out.println(REFUSED + "Nothing to do with " + card + " right now, or it was unselected.");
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
            final boolean myTurn = isLocalPlayer(game.getPlayerTurn());
            if (game.getTurn() != turnPrinted) {
                choicesPrinted.clear();
                if (myTurn) { // a full overview for every turn of one's own
                    playersPrinted.clear();
                    handPrinted = null;
                }
            }
            turnPrinted = game.getTurn();
            final String phase = "== T" + turnPrinted + " " + game.getPlayerTurn() + ", " + name(game.getPhase());
            if (!phase.equals(phasePrinted)) {
                phasePrinted = phase;
                out.println(phase);
            }
            final String changes = game.getPlayers().stream().map(this::changes).filter(c -> !c.isEmpty()).collect(Collectors.joining(" | "));
            if (!changes.isEmpty()) {
                out.println(changes);
            }
        }
        if (isPriorityPrompt()) {
            printStack(false);
            printHand(me);
            // The names of the cards in hand are known
            final Set<CardView> actionable = new LinkedHashSet<>(Lists.newArrayList(getSelection().actionable()));
            final List<String> playable = new ArrayList<>();
            final String fromHand = actionable.stream().filter(c -> c.getZone() == ZoneType.Hand).map(c -> "" + c.getId()).collect(Collectors.joining(" "));
            if (!fromHand.isEmpty()) { playable.add(fromHand); }
            actionable.stream().filter(c -> c.getZone() != ZoneType.Hand).forEach(c -> playable.add(nameAndId(c)));
            if (!playable.isEmpty()) {
                out.println("Playable: " + String.join(", ", playable));
            }
        } else {
            // Abilities without a description leave a lone dash
            promptMessage.replaceAll("(?m)^\\s*-\\s*\\R", "").lines().map(this::shorten).forEach(out::println);
            if (game.getPhase() == null) { // mulligans
                printCards("Hand", me.getHand());
            }
            final CombatView combat = game.getCombat();
            if (combat != null) {
                printCombat(combat);
            }
            // The auto-pay plan lists its cards twice
            printKnown("Usable", new LinkedHashSet<>(getSelection().actionable()));
            printChoices(getSelection().cards());
            final String targets = getSelection().targets().stream().map(ConsoleGuiGame::label).collect(Collectors.joining(", "));
            if (!targets.isEmpty()) {
                out.println("Other choices: " + targets);
            }
        }
        final List<String> buttons = new ArrayList<>();
        if (canLeaveMainPhase()) {
            buttons.add("phase");
        } else if (okEnabled) {
            buttons.add(isPriorityPrompt() ? "ok = pass" : isUsual(okLabel) ? "ok" : "ok = " + okLabel);
        }
        if (isPriorityPrompt()) {
            if (seats.size() == 1 && controller().canUndoLastAction()) { buttons.add("undo"); }
        } else if (cancelEnabled && !isUsual(cancelLabel)) {
            buttons.add((isAlphaStrike() ? "all = " : "no = ") + cancelLabel);
        }
        if (!buttons.isEmpty()) {
            out.println("[" + String.join(", ", buttons) + "]");
        }
    }

    private boolean isAlphaStrike() {
        return controller().getInputQueue().getInput() instanceof InputAttack && cancelLabel.equals(Localizer.getInstance().getMessage("lblAlphaStrike"));
    }

    /** Labels that say no more than ok and no do. */
    private static boolean isUsual(final String label) {
        final Localizer localizer = Localizer.getInstance();
        return List.of(localizer.getMessage("lblOK"), localizer.getMessage("lblAuto"), localizer.getMessage("lblCancel")).contains(label);
    }

    private boolean isPriorityPrompt() {
        return controller().getInputQueue().getInput() instanceof InputPassPriority;
    }

    /** Passing priority would skip to the next phase, instead of letting something resolve. */
    private boolean canLeaveMainPhase() {
        final PhaseType phase = getGameView().getPhase();
        return isPriorityPrompt() && isLocalPlayer(getGameView().getPlayerTurn()) && getGameView().getStack().isEmpty()
                && (phase == PhaseType.MAIN1 || phase == PhaseType.MAIN2);
    }

    /** Short, and what the stop command takes. */
    private static String name(final PhaseType phase) {
        return phase.name().toLowerCase().replace('_', ' ');
    }

    private void printHand(final PlayerView me) {
        final Map<Integer, CardView> hand = new LinkedHashMap<>();
        if (me.getHand() != null) { me.getHand().forEach(c -> hand.put(c.getId(), c)); }
        if (handPrinted == null) {
            printCards("Hand", hand.values());
        } else {
            final List<CardView> added = hand.values().stream().filter(c -> !handPrinted.containsKey(c.getId())).collect(Collectors.toList());
            final Set<Integer> gone = new TreeSet<>(handPrinted.keySet());
            gone.removeAll(hand.keySet());
            printCards("Hand gains", added);
            if (!gone.isEmpty()) {
                out.println("Hand loses " + ranges(gone));
            }
        }
        handPrinted = hand;
    }

    private void printChoices(final Iterable<CardView> cards) {
        final Map<String, List<CardView>> zones = new LinkedHashMap<>();
        for (final CardView c : cards) {
            final boolean plain = c.getZone() == null || c.getZone() == ZoneType.Battlefield;
            zones.computeIfAbsent(plain ? "Choices" : "Choices in " + c.getZone().name().toLowerCase(), k -> new ArrayList<>()).add(c);
        }
        zones.forEach((title, list) -> {
            if (title.equals("Choices")) { // tapped, damaged and so on
                printCards(title, list);
            } else {
                printKnown(title, list);
            }
        });
    }

    /** Names the cards the first time in a turn, and then only gives their numbers. */
    private void printKnown(final String title, final Collection<CardView> cards) {
        final Set<Integer> known = cards.stream().map(CardView::getId).filter(choicesPrinted::contains).collect(Collectors.toCollection(TreeSet::new));
        final List<String> shown = new ArrayList<>();
        // Not the numbers of hundreds of tokens
        final Map<String, List<Integer>> sameName = cards.stream().collect(Collectors.groupingBy(CardView::getName,
                Collectors.mapping(CardView::getId, Collectors.toList())));
        sameName.values().stream().filter(ids -> ids.size() > MANY).forEach(ids -> {
            ids.forEach(known::remove);
            ids.forEach(choicesPrinted::remove);
        });
        if (!known.isEmpty()) { shown.add(ranges(known)); }
        shown.addAll(describeAll(cards.stream().filter(c -> choicesPrinted.add(c.getId())).collect(Collectors.toList()), this::nameAndId));
        if (!shown.isEmpty()) {
            out.println(title + ": " + String.join(", ", shown));
        }
    }

    private static String label(final TrackableObject o) {
        if (o instanceof PlayerView p) { return p + " (p" + p.getId() + ")"; }
        if (o instanceof StackItemView s) { return s + " (s" + s.getId() + ")"; }
        return String.valueOf(o);
    }

    private static Map<String, String> status(final PlayerView p) {
        final Map<String, String> status = new LinkedHashMap<>();
        if (p.getHasLost()) {
            status.put("LOST", "");
            return status;
        }
        status.put("life", "" + p.getLife());
        status.put("hand", "" + p.getZoneSize(ZoneType.Hand));
        status.put("lib", "" + p.getZoneSize(ZoneType.Library));
        if (p.getCounters() != null && !p.getCounters().isEmpty()) {
            status.put("counters", p.getCounters().toString());
        }
        final StringBuilder mana = new StringBuilder();
        for (final byte color : ManaAtom.MANATYPES) {
            mana.append(StringUtils.repeat(MagicColor.toShortString(color), p.getMana(color)));
        }
        if (mana.length() > 0) {
            status.put("mana", mana.toString());
        }
        return status;
    }

    private static String describe(final PlayerView p) {
        return "p" + p.getId() + " " + p + " " + join(status(p));
    }

    private static String join(final Map<String, String> status) {
        return status.entrySet().stream().map(e -> (e.getKey() + " " + e.getValue()).trim()).collect(Collectors.joining(" "));
    }

    /** What is new about a player since the last time, or everything the first time. */
    private String changes(final PlayerView p) {
        final Map<String, String> now = status(p);
        final Map<String, String> before = playersPrinted.put(p.getId(), now);
        if (before == null) { return describe(p); }
        final Map<String, String> changed = new LinkedHashMap<>(now);
        changed.entrySet().removeAll(before.entrySet());
        if (!p.getHasLost()) {
            before.keySet().stream().filter(k -> !now.containsKey(k)).forEach(k -> changed.put("no " + k, ""));
        }
        return changed.isEmpty() ? "" : "p" + p.getId() + " " + join(changed);
    }

    private String nameAndId(final CardView c) {
        return mayView(c) ? c.getCurrentState().getName() + " (" + c.getId() + ")" : describe(c);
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
            if (state.isCreature() && c.isSick()) { notes.add("sick"); }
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
        return describeAll(cards, this::describe);
    }

    private static List<String> describeAll(final Iterable<CardView> cards, final Function<CardView, String> describer) {
        final Map<String, Set<Integer>> groups = new LinkedHashMap<>();
        for (final CardView c : cards) {
            groups.computeIfAbsent(describer.apply(c).replace("(" + c.getId() + ")", "(#)"), k -> new TreeSet<>()).add(c.getId());
        }
        final List<String> result = new ArrayList<>();
        groups.forEach((text, ids) -> result.add((ids.size() > 1 ? ids.size() + "x " : "") + text.replace("(#)", "(" + shortRanges(ids) + ")")));
        return result;
    }

    /** For cards that are all the same: the first few numbers and the last one, if there are many. */
    static String shortRanges(final Set<Integer> sortedIds) {
        final String[] parts = ranges(sortedIds).split(" ");
        return parts.length <= MANY ? String.join(" ", parts)
                : String.join(" ", Arrays.copyOf(parts, 3)) + " ... " + parts[parts.length - 1];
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

    private void printBoard(final Iterable<PlayerView> players) {
        for (final PlayerView p : players) {
            out.println(describe(p) + " graveyard " + p.getZoneSize(ZoneType.Graveyard) + " exile " + p.getZoneSize(ZoneType.Exile));
            // Effects and emblems live in the command zone too, but only commanders are worth a line
            final List<String> commanders = describeAll(p.getCommand().stream().filter(CardView::isCommander).collect(Collectors.toList()), this::nameAndId);
            if (!commanders.isEmpty()) {
                out.println("  Command: " + String.join(", ", commanders));
            }
            printCards("  Lands", p.getBattlefield().stream().filter(c -> isPlainLand(c) && !c.isTapped()).collect(Collectors.toList()));
            final List<String> tapped = describeAll(p.getBattlefield().stream().filter(c -> isPlainLand(c) && c.isTapped()).collect(Collectors.toList()),
                    c -> describe(c).replace(" [tapped]", ""));
            if (!tapped.isEmpty()) {
                out.println("  Lands, tapped: " + String.join(", ", tapped));
            }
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
        final List<String> known = new ArrayList<>();
        for (final StackItemView item : getGameView().getStack()) {
            if (!stackPrinted.add(item.getId()) && !full) {
                known.add("s" + item.getId());
                continue;
            }
            final String text = full ? item.toString() : brief(item.toString());
            items.computeIfAbsent(text, k -> new ArrayList<>()).add("s" + item.getId());
        }
        items.forEach((text, ids) -> out.println("Stack: " + (ids.size() > 1 ? ids.size() + "x " : "") + text + " (" + String.join(" ", ids) + ")"));
        if (!known.isEmpty()) {
            out.println("Still on the stack: " + String.join(" ", known));
        }
    }

    /** Rules text is only shown in full the first time. */
    private String brief(final String text) {
        final String rules = TARGETS.matcher(CAUSE.matcher(text).replaceAll("")).replaceAll("").trim();
        final Matcher targets = TARGETS.matcher(text);
        final String shown = shorten(rules);
        return targets.find() && !targets.group(1).isEmpty() ? shown + " -> " + targets.group(1) : shown;
    }

    private String shorten(final String text) {
        if (knownTexts.add(text)) { return text; }
        final Matcher named = NAMED_TEXT.matcher(text);
        if (named.matches()) { return named.group(1); }
        return text.length() <= KNOWN_TEXT_LENGTH ? text : text.substring(0, KNOWN_TEXT_LENGTH) + "...";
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
                case TURN -> e.message().replaceFirst("^Turn (\\d+) \\((.*)\\)$", "T$1 $2");
                case STACK_RESOLVE -> "Resolve: " + brief(e.message());
                default -> e.type().getCaption() + ": " + e.message();
            };
            for (final String line : text.split("\n")) {
                // The life total says it as well
                if (e.type() == GameLogEntryType.DAMAGE && line.contains(" non-combat damage to ")
                        && getGameView().getPlayers().stream().anyMatch(p -> line.endsWith(" to " + p + "."))) {
                    continue;
                }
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
            for (final PlayerView p : getGameView().getPlayers()) { // no need to say it again in the status line
                final Map<String, String> printed = playersPrinted.get(p.getId());
                if (printed != null && life.containsKey(p.toString())) { printed.put("life", life.get(p.toString())[1]); }
            }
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
        final boolean mine = isLocalPlayer(playerTurn);
        if (phase == PhaseType.UPKEEP && mine && (passingTo == phase || upkeepTurn == getGameView().getTurn())
                || phase == PhaseType.END_OF_TURN && !mine && passingTo == phase && isMyTurnNext()) {
            return false;
        }
        return !(mine ? myStops : opponentStops).contains(phase);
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
                out.println(REFUSED + e.getMessage());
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
        if (casting != null && !casting.targets.isEmpty() && min <= 1 && max >= 1) {
            for (final T choice : choices) {
                if (casting.targets.peek().equalsIgnoreCase(idOf(choice))) {
                    casting.targets.poll();
                    return new ArrayList<>(List.of(choice));
                }
            }
        }
        final List<String> names = choices.stream().map(c -> display(c, display)).collect(Collectors.toList());
        printNewLogEntries();
        out.println();
        out.println(message);
        printOptions(names, "");
        final boolean presetValid = preset.size() >= min && preset.size() <= max;
        out.println("[choose " + (min == max ? min : min + "-" + max) + (!presetValid ? ""
                : preset.isEmpty() ? ", no = none" : ", empty = " + (preset.equals(choices) ? "in this order" : preset.stream().map(c -> display(c, display)).collect(Collectors.joining(", ")))) + "]");
        while (true) {
            final String answer = readLine();
            if (presetValid && (answer.isEmpty() || answer.equalsIgnoreCase("ok") && !preset.isEmpty())) {
                if (isUnread(message)) { continue; }
                return new ArrayList<>(preset);
            }
            if (answer.equalsIgnoreCase("quit")) {
                throw new QuitException();
            }
            if (min == 0 && answer.matches("(?i)no|none") && names.stream().noneMatch(answer::equalsIgnoreCase)) {
                if (isUnread(message)) { continue; }
                return new ArrayList<>();
            }
            try {
                // It could have been meant for an earlier question, and would find nothing in a search
                require(min > 0 || !answer.equalsIgnoreCase("ok"), "Choose something, or no for none.");
                final Set<Integer> picked = parsePicks(answer, names);
                if (picked == null) {
                    continue;
                }
                require(picked.size() >= min && picked.size() <= max, "Choose " + (min == max ? min : min + " to " + max) + (max > 1 ? ", all in one command like \"1 2\"." : "."));
                return picked.stream().map(choices::get).collect(Collectors.toCollection(ArrayList::new));
            } catch (final IllegalArgumentException e) {
                out.println(REFUSED + e.getMessage());
            }
        }
    }

    /** Refuses an answer that was written before the question came up for the first time. */
    private boolean isUnread(final String question) {
        try {
            requireKnownQuestion(question);
            return false;
        } catch (final IllegalArgumentException e) {
            out.println(REFUSED + e.getMessage());
            return true;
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
                out.println(REFUSED + e.getMessage());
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
