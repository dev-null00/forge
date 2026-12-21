package forge.view;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.game.GameLogEntry;
import forge.game.GameLogEntryType;
import forge.game.GameView;
import forge.game.card.CardView;
import forge.game.card.CardView.CardStateView;
import forge.game.combat.CombatView;
import forge.game.player.PlayerView;
import forge.game.spellability.StackItemView;
import forge.game.zone.ZoneType;

/**
 * Writes a game to game.jsonl in a folder of its own, for forge-cli replay: the log, the players' notes, and
 * everything on the table and in the hands. Each line is an object with a type:
 * game (the players), card (details, once for each different card), log, note, undo, and
 * state (only the parts that changed, by the names given in {@link #writeState}).
 */
final class GameRecorder {
    private static final List<ZoneType> ZONES = List.of(ZoneType.Battlefield, ZoneType.Hand, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Command);

    private final File dir;
    private final List<Deck> decks;
    private BufferedWriter out;
    private GameView game;
    private int logged;
    private final Map<String, String> written = new HashMap<>();
    /** The numbers of the card details written so far. */
    private final Map<String, Integer> cards = new HashMap<>();

    /** Creates a folder for the game in the given one. */
    GameRecorder(final File parent, final List<Deck> decks) throws IOException {
        this.decks = decks;
        final String name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")) + "_"
                + decks.stream().map(d -> d.getName().replaceAll("[^\\p{L}\\p{N}]+", "-")).collect(Collectors.joining("_"));
        final String shortName = name.substring(0, Math.min(name.length(), 120));
        Files.createDirectories(parent.toPath());
        File folder = new File(parent, shortName);
        for (int i = 2; !folder.mkdir(); i++) { // several games can start in the same second
            if (!folder.exists()) { throw new IOException("Can't create " + folder); }
            folder = new File(parent, shortName + "_" + i);
        }
        dir = folder;
        out = Files.newBufferedWriter(new File(dir, "game.jsonl").toPath(), StandardCharsets.UTF_8);
    }

    File getDir() { return dir; }

    /** Called by every seat, but the game only begins once. */
    synchronized void begin(final GameView gameView) {
        if (game != null) { return; }
        game = gameView;
        final JsonObject line = line("game");
        line.addProperty("date", LocalDateTime.now().withNano(0).toString());
        line.addProperty("format", game.getGameType().name());
        final JsonArray players = new JsonArray();
        for (final PlayerView p : game.getPlayers()) {
            final JsonObject player = new JsonObject();
            player.addProperty("id", p.getId());
            player.addProperty("seat", players.size() + 1);
            player.addProperty("name", p.getName());
            if (players.size() < decks.size()) { player.addProperty("deck", decks.get(players.size()).getName()); } // goldfish have none
            players.add(player);
        }
        line.add("players", players);
        write(line);
        game.getGameLog().addObserver((log, arg) -> update());
        flush();
    }

    synchronized void note(final PlayerView player, final String text) {
        update();
        writeState();
        final JsonObject line = line("note");
        line.addProperty("player", player.getId());
        line.addProperty("text", text);
        write(line);
        flush();
    }

    synchronized void finish() {
        if (game != null) {
            update();
            writeState();
        }
        try {
            if (out != null) { out.close(); }
        } catch (final IOException e) {
            fail(e);
        }
        out = null;
    }

    private synchronized void update() {
        final List<GameLogEntry> log = game.getGameLog().getAllEntries();
        if (log.size() < logged) {
            logged = log.size();
            write(line("undo"));
            writeState();
        }
        for (; logged < log.size(); logged++) {
            final GameLogEntry entry = log.get(logged);
            if (entry.type() == GameLogEntryType.MANA) { continue; }
            final JsonObject line = line("log");
            line.addProperty("kind", entry.type().name());
            line.addProperty("text", entry.message());
            write(line);
            writeState();
        }
        flush(); // a game may be stopped at any time
    }

    private void writeState() {
        final JsonObject changes = new JsonObject();
        final JsonObject turn = new JsonObject();
        turn.addProperty("turn", game.getTurn());
        turn.addProperty("phase", game.getPhase() == null ? "" : game.getPhase().nameForUi);
        if (game.getPlayerTurn() != null) { turn.addProperty("player", game.getPlayerTurn().getId()); }
        put(changes, "turn", turn);

        final JsonArray stack = new JsonArray();
        for (final StackItemView item : game.getStack()) {
            final JsonObject o = new JsonObject();
            o.addProperty("text", item.getText());
            if (item.getSourceCard() != null) { o.addProperty("card", cardNumber(item.getSourceCard())); }
            if (item.getActivatingPlayer() != null) { o.addProperty("player", item.getActivatingPlayer().getId()); }
            stack.add(o);
        }
        put(changes, "stack", stack);

        final JsonArray attacks = new JsonArray();
        final CombatView combat = game.getCombat();
        if (combat != null) {
            for (final CardView attacker : combat.getAttackers()) {
                final JsonObject o = new JsonObject();
                o.addProperty("attacker", attacker.getId());
                o.addProperty("defender", String.valueOf(combat.getDefender(attacker)));
                final JsonArray blockers = new JsonArray();
                if (combat.getBlockers(attacker) != null) {
                    combat.getBlockers(attacker).forEach(b -> blockers.add(b.getId()));
                }
                o.add("blockers", blockers);
                attacks.add(o);
            }
        }
        put(changes, "combat", attacks);

        for (final PlayerView p : game.getPlayers()) {
            final JsonObject player = new JsonObject();
            player.addProperty("life", p.getLife());
            player.addProperty("library", p.getZoneSize(ZoneType.Library));
            if (p.getCounters() != null && !p.getCounters().isEmpty()) { player.addProperty("counters", p.getCounters().toString()); }
            if (p.getHasLost()) { player.addProperty("lost", true); }
            put(changes, "player" + p.getId(), player);
            for (final ZoneType zone : ZONES) {
                final JsonArray list = new JsonArray();
                if (p.getCards(zone) != null) {
                    p.getCards(zone).forEach(c -> list.add(card(c, zone == ZoneType.Battlefield)));
                }
                put(changes, zone.name() + p.getId(), list);
            }
        }
        if (changes.size() > 0) {
            final JsonObject line = line("state");
            line.add("set", changes);
            write(line);
        }
    }

    private void put(final JsonObject changes, final String key, final JsonElement value) {
        if (!value.toString().equals(written.put(key, value.toString()))) { changes.add(key, value); }
    }

    private JsonObject card(final CardView c, final boolean onBattlefield) {
        final CardStateView state = c.getCurrentState();
        final JsonObject o = new JsonObject();
        o.addProperty("id", c.getId());
        o.addProperty("card", cardNumber(c));
        if (state.isCreature()) { o.addProperty("pt", state.getPower() + "/" + state.getToughness()); }
        if (c.isCommander()) { o.addProperty("commander", true); }
        if (c.getCounters() != null && !c.getCounters().isEmpty()) { o.addProperty("counters", c.getCounters().toString()); }
        if (onBattlefield) {
            if (state.isPlaneswalker()) { o.addProperty("loyalty", state.getLoyalty()); }
            if (c.isTapped()) { o.addProperty("tapped", true); }
            if (c.isSick()) { o.addProperty("sick", true); }
            if (c.isPhasedOut()) { o.addProperty("phased", true); }
            if (c.getDamage() > 0) { o.addProperty("damage", c.getDamage()); }
            if (c.getEntityAttachedTo() != null) { o.addProperty("on", c.getEntityAttachedTo().toString()); }
        }
        return o;
    }

    /** The number of the card's details, which are written when they are new. */
    private int cardNumber(final CardView c) {
        final CardStateView state = c.getCurrentState();
        final JsonObject details = new JsonObject();
        details.addProperty("name", state.getName());
        details.addProperty("cost", state.getManaCost() == null || state.getManaCost().isNoCost() ? "" : state.getManaCost().toString());
        details.addProperty("types", String.valueOf(state.getType()));
        details.addProperty("text", state.getOracleText());
        details.addProperty("colors", String.valueOf(state.getColors()));
        if (c.isToken()) { details.addProperty("token", true); }
        final Integer known = cards.get(details.toString());
        if (known != null) { return known; }
        final int number = cards.size();
        cards.put(details.toString(), number);
        final JsonObject line = line("card");
        line.addProperty("number", number);
        details.entrySet().forEach(e -> line.add(e.getKey(), e.getValue()));
        write(line);
        return number;
    }

    private static JsonObject line(final String type) {
        final JsonObject line = new JsonObject();
        line.addProperty("type", type);
        return line;
    }

    private void write(final JsonObject line) {
        try {
            if (out != null) {
                out.write(line.toString());
                out.write('\n');
            }
        } catch (final IOException e) {
            fail(e);
        }
    }

    private void flush() {
        try {
            if (out != null) { out.flush(); }
        } catch (final IOException e) {
            fail(e);
        }
    }

    /** The game goes on without being recorded. */
    private void fail(final IOException e) {
        out = null;
        System.err.println("The game is not recorded any further: " + e.getMessage());
    }
}
