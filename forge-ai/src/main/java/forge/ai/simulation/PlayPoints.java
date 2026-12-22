package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import forge.ai.ComputerUtilCard;
import forge.game.GameEntity;
import forge.game.ability.ApiType;
import forge.ai.ComputerUtilMana;
import forge.game.card.Card;
import forge.game.cost.Cost;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The plan of one deck, read from a file of {@code res/lists/ai-plans}: which plays are worth more than the rollouts can
 * see, because they pay off turns later. The points are added to the value of the play when the rollouts compare it, and
 * a play that has points is always compared, also if the heuristics turned it down. Points are no orders.
 * <p>
 * {@code commander | Name} says whose plan it is; every other line is {@code condition | cards | points}. If several lines
 * fit a play, the best one counts.
 */
public final class PlayPoints {
    private static final boolean LOG = Boolean.getBoolean("forge.ai.plan.log");
    /** Mana of a card up to which it is a ramp play. */
    private static final int RAMP = 3;
    private static final int HOLD_PERCENT = 40; // a deck that races for its combo keeps less mana open, until somebody shows one

    private enum Condition { ALWAYS, MANA_BELOW, MANA_FROM, COMBO_NEXT, GRAVEYARD, REANIMATION_IN_HAND, THREAT }

    /** How soon the combo is there if the play is made. */
    enum When { NOW, NEXT, LATER }

    private static final Set<String> CLASSES = Set.of("commander", "ramp", "tutors", "pieces", "permanents", "reanimation", "hold");

    private record Line(Condition condition, int number, Set<String> cards, int points) { }

    private static Supplier<List<List<String>>> files;
    private static List<PlayPoints> plans;
    private static List<String> problems = Collections.emptyList();

    private String commander = "";
    private final List<Line> lines = new ArrayList<>();
    /** The cards named in the file, as written (for the data test). */
    final List<String> names = new ArrayList<>();

    private PlayPoints() {
    }

    // ------------------------------------------------------------------------------------------------ the files

    /** Says where the plans are: the supplier returns the lines of each file (forge-ai cannot see the resource folder). */
    public static synchronized void configure(final Supplier<List<List<String>>> source) {
        files = source;
        plans = null;
    }

    static synchronized List<PlayPoints> plans() {
        if (plans == null) {
            final List<String> found = new ArrayList<>();
            final List<PlayPoints> read = new ArrayList<>();
            if (files != null) {
                for (final List<String> file : files.get()) {
                    read.add(parse(file, found));
                }
            }
            found.forEach(p -> System.err.println("PlayPoints: " + p));
            problems = found;
            plans = read;
        }
        return plans;
    }

    /** The lines that could not be read (for the data test). */
    static synchronized List<String> problems() {
        plans();
        return problems;
    }

    static PlayPoints parse(final List<String> file, final List<String> problemList) {
        final PlayPoints plan = new PlayPoints();
        for (final String raw : file) {
            final String line = raw.replaceAll("#.*", "").trim();
            if (line.isEmpty()) {
                continue;
            }
            final String[] parts = line.split("\\s*\\|\\s*");
            if (parts.length == 2 && parts[0].equals("commander")) {
                plan.commander = parts[1];
                plan.names.add(parts[1]);
                continue;
            }
            try {
                final String number = parts[0].replaceAll("\\D+", "");
                final Condition condition = Condition.valueOf(parts[0].replaceAll("\\d+", "").trim().toUpperCase().replace(' ', '_'));
                final Set<String> cards = new LinkedHashSet<>();
                for (final String card : parts[1].split(" / ")) {
                    if (CLASSES.contains(card)) {
                        cards.add(card);
                    } else {
                        cards.add(AiCardLists.normalize(card));
                        plan.names.add(card);
                    }
                }
                plan.lines.add(new Line(condition, number.isEmpty() ? 0 : Integer.parseInt(number), cards, Integer.parseInt(parts[2])));
            } catch (final RuntimeException e) {
                problemList.add("'" + line + "': expected  condition | cards | points");
            }
        }
        if (plan.commander.isEmpty()) {
            problemList.add("a plan without a commander line");
        }
        return plan;
    }

    /** The plan of the player's deck, or null. */
    public static PlayPoints of(final Player ai) {
        for (final Card c : ai.getCommanders()) {
            for (final PlayPoints plan : plans()) {
                if (plan.commander.equals(c.getName())) {
                    return plan;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ the points

    /**
     * Gives points to the plays of this decision, and adds those that have some to the list to compare.
     *
     * @param offered  all plays that the AI has now
     * @param approved those that the heuristics want
     * @param extras   those that are compared as well
     */
    public static void apply(final Player ai, final List<SpellAbility> offered, final List<SpellAbility> approved,
                             final List<SpellAbility> extras, final FlatMonteCarloPicker.Config cfg, final Predicate<SpellAbility> approve) {
        final PlayPoints plan = of(ai);
        if (plan == null || cfg == null) {
            return;
        }
        if (ComboCatalog.visibleThreat(ai) == 0) {
            cfg.holdManaWeightPercent = Math.min(cfg.holdManaWeightPercent, HOLD_PERCENT);
        }
        final Map<SpellAbility, When> combo = CatalogPlan.plays(ai, offered, approve);
        final Map<SpellAbility, Integer> points = new IdentityHashMap<>();
        for (final SpellAbility sa : offered) {
            final int value = plan.points(ai, sa, combo.get(sa));
            if (value <= 0 && !combo.containsKey(sa)) {
                continue;
            }
            if (!approved.contains(sa)) {
                sa.setActivatingPlayer(ai);
                if (!aim(ai, sa) || !approve.test(sa)) {
                    continue;
                }
                extras.remove(sa);
                extras.add(0, sa);
                cfg.extraCandidates++;
            }
            points.put(sa, value);
        }
        final int hold = plan.points(ai, null, null);
        if (hold > 0) {
            points.put(null, hold);
        }
        cfg.points = points;
    }

    private int points(final Player ai, final SpellAbility sa, final When when) {
        int best = 0;
        for (final Line line : lines) {
            if (line.points > best && line.cards.stream().anyMatch(c -> fits(ai, c, sa, when)) && holds(ai, line, when)) {
                best = line.points;
            }
        }
        return best;
    }

    private static boolean fits(final Player ai, final String card, final SpellAbility sa, final When when) {
        if (sa == null) {
            return card.equals("hold");
        }
        final Card host = sa.getHostCard();
        if (!sa.isSpell() || host == null || !ai.equals(host.getController())) {
            return false;
        }
        return switch (card) {
            case "hold" -> false;
            case "commander" -> host.isCommander();
            case "ramp" -> host.isPermanent() && !host.isLand() && host.getCMC() <= RAMP && !host.getManaAbilities().isEmpty();
            case "tutors" -> when != null && CatalogPlan.search(sa) != null;
            case "pieces" -> when != null && CatalogPlan.search(sa) == null;
            case "permanents" -> host.isPermanent() && !host.isLand();
            case "reanimation" -> ComboPlan.isReanimationSpell(host);
            default -> card.equals(AiCardLists.normalize(host.getName()));
        };
    }

    private static boolean holds(final Player ai, final Line line, final When when) {
        return switch (line.condition) {
            case ALWAYS -> true;
            case MANA_BELOW -> sources(ai) < line.number;
            case MANA_FROM -> sources(ai) >= line.number;
            case COMBO_NEXT -> when == When.NOW || when == When.NEXT;
            case GRAVEYARD -> ai.getCardsIn(ZoneType.Graveyard).stream().anyMatch(c -> c.isCreature() && c.getCMC() >= line.number);
            case REANIMATION_IN_HAND -> ai.getCardsIn(ZoneType.Hand).stream().anyMatch(ComboPlan::isReanimationSpell);
            case THREAT -> ComboCatalog.visibleThreat(ai) > 0;
        };
    }

    /** The lands and other permanents that make mana. */
    static int sources(final Player ai) {
        return (int) ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> !c.getManaAbilities().isEmpty()).count();
    }

    /** Whether a trigger before the first main phase asks for mana that the hand can use (Ghostly Pilferer, Mana Vault). */
    public static boolean needsMana(final Player ai, final SpellAbility sa) {
        return sa.getPayCosts() != null && ai.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.MAIN1)
                && needsMana(ai, sa.getPayCosts());
    }

    /** The same for the tax of an opponent's card that otherwise gives them a Treasure or a card (Smothering Tithe, Rhystic Study). */
    public static boolean refusesTax(final Player ai, final SpellAbility sa, final Cost tax) {
        return (sa.getApi() == ApiType.Token || sa.getApi() == ApiType.Draw) && ai.getOpponents().contains(sa.getActivatingPlayer())
                && needsMana(ai, tax);
    }

    private static boolean needsMana(final Player ai, final Cost price) {
        if (of(ai) == null || !price.hasManaCost() || !ai.getGame().getPhaseHandler().isPlayerTurn(ai)) {
            return false;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai)
                + (ai.getCardsIn(ZoneType.Hand).stream().anyMatch(Card::isLand) ? 1 : 0);
        final int cost = price.getTotalMana().getCMC();
        return used(ai, mana) >= used(ai, mana - cost) + Math.min(2, cost);
    }

    /** The most of the mana that spells of the hand can use, instants aside. */
    private static int used(final Player ai, final int mana) {
        final boolean[] sums = new boolean[Math.max(0, mana) + 1];
        sums[0] = true;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            for (int i = sums.length - 1; !c.isLand() && !c.isInstant() && i >= c.getCMC(); i--) {
                sums[i] |= sums[i - c.getCMC()];
            }
        }
        int most = sums.length - 1;
        while (!sums[most]) {
            most--;
        }
        return most;
    }

    /** Aims a spell that returns creatures at the best ones of the own graveyard. @return whether all targets are chosen */
    static boolean aim(final Player ai, final SpellAbility spell) {
        for (SpellAbility sa = spell; sa != null; sa = sa.getSubAbility()) {
            if (!sa.usesTargeting()) {
                continue;
            }
            if (sa.getApi() != ApiType.Attach && !(sa.getApi() == ApiType.ChangeZone && "Graveyard".equals(sa.getParam("Origin")))) {
                return false;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            final SpellAbility part = sa;
            final List<Card> best = new ArrayList<>(ai.getCardsIn(ZoneType.Graveyard));
            best.removeIf(c -> !c.isCreature() || !part.canTarget(c));
            best.sort((a, b) -> ComputerUtilCard.evaluateCreature(b) - ComputerUtilCard.evaluateCreature(a));
            for (final GameEntity c : best) {
                if (sa.getTargets().size() < sa.getMaxTargets()) {
                    sa.getTargets().add(c);
                }
            }
            if (sa.getTargets().isEmpty() || sa.getTargets().size() < sa.getMinTargets()) {
                sa.resetTargets();
                return false;
            }
        }
        return true;
    }

    /** Notes a choice that would have been another one without the points. */
    static void log(final Player ai, final String chosen, final int points, final String other) {
        if (LOG) {
            System.err.println("[plan] T" + ai.getGame().getPhaseHandler().getTurn() + " " + ai.getName() + " | " + chosen + " | +"
                    + points + " | instead of " + other);
        }
    }

    /** Notes a decision in which points were given. */
    static void logCompared(final Player ai) {
        if (LOG) {
            System.err.println("[plan-seen] T" + ai.getGame().getPhaseHandler().getTurn() + " " + ai.getName());
        }
    }
}
