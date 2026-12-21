package forge.gamemodes.match;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import forge.ai.LobbyPlayerGoldfish;
import forge.deck.Deck;
import forge.game.GameType;
import forge.game.ability.effects.DetachedCardEffect;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.replacement.ReplacementHandler;
import forge.game.zone.ZoneType;
import forge.gui.GuiBase;
import forge.util.Localizer;
import forge.util.MyRandom;

/**
 * Builds the opponent seats for a goldfish game: players that do nothing at
 * all, so you can play your own deck out as if it were a real game.
 *
 * Each goldfish still needs a library, otherwise it would lose to drawing from
 * an empty one on its first turn. It gets a pile of basic lands it never plays,
 * large enough that decking is never what decides the game.
 */
public final class GoldfishOpponent {
    private static final int LIBRARY_SIZE = 250;
    private static final String LIBRARY_CARD = "Plains";

    private GoldfishOpponent() { }

    /**
     * @param variants the variants the game is being played with, so each goldfish starts on the
     *                 same life total its format gives a real opponent (40 in Commander, and so on).
     * @param count    how many goldfish to play against, each on its own team.
     */
    public static List<RegisteredPlayer> register(final Set<GameType> variants, final int count) {
        final String baseName = Localizer.getInstance().getMessage("lblGoldfishOpponentName");
        final List<RegisteredPlayer> opponents = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            opponents.add(create(variants, count == 1 ? baseName : baseName + " " + i, count + 1));
        }
        return opponents;
    }

    /**
     * Prevents all damage opponents' sources would deal to the player. A goldfish never attacks by
     * choice, but it can be made to, for example by goading a creature it was given.
     */
    public static void preventOpponentDamage(final Player player) {
        final DetachedCardEffect effect = new DetachedCardEffect(player, "Goldfish Effect");
        effect.addReplacementEffect(ReplacementHandler.parseReplacement(
                "Event$ DamageDone | ActiveZones$ Command | ValidSource$ Card.OppCtrl,Emblem.OppCtrl | ValidTarget$ You"
                        + " | Prevent$ True | Description$ Prevent all damage sources your opponents control would deal to you.",
                effect, true));
        player.getZone(ZoneType.Command).add(effect);
    }

    private static RegisteredPlayer create(final Set<GameType> variants, final String name, final int playerCount) {
        final Deck deck = new Deck(name);
        deck.getMain().add(LIBRARY_CARD, LIBRARY_SIZE);

        //the goldfish has no commander of its own, it just needs the format's starting life
        final RegisteredPlayer goldfish = variants.isEmpty() ? new RegisteredPlayer(deck)
                : RegisteredPlayer.forVariants(playerCount, variants, deck, null, false, null, null);

        final LobbyPlayerGoldfish player = new LobbyPlayerGoldfish(name);
        final int avatarCount = GuiBase.getInterface().getAvatarCount();
        player.setAvatarIndex(avatarCount == 0 ? 0 : MyRandom.getRandom().nextInt(avatarCount));
        final int sleeveCount = GuiBase.getInterface().getSleevesCount();
        player.setSleeveIndex(sleeveCount == 0 ? 0 : MyRandom.getRandom().nextInt(sleeveCount));

        return goldfish.setPlayer(player);
    }
}
