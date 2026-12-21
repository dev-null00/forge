package forge.screens.home.sanctioned;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import javax.swing.SwingUtilities;

import forge.deck.Deck;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.player.RegisteredPlayer;
import forge.gamemodes.match.GoldfishOpponent;
import forge.gamemodes.match.HostedMatch;
import forge.gui.GuiBase;
import forge.gui.SOverlayUtils;
import forge.gui.framework.ICDoc;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.toolbox.FOptionPane;
import forge.util.Localizer;

/**
 * Controls the goldfish submenu in the home UI.
 *
 * <br><br><i>(C at beginning of class name denotes a control class.)</i>
 */
public enum CSubmenuGoldfish implements ICDoc {
    SINGLETON_INSTANCE;

    private final VSubmenuGoldfish view = VSubmenuGoldfish.SINGLETON_INSTANCE;

    @Override
    public void register() {
    }

    @Override
    public void initialize() {
        view.getBtnStart().addActionListener(e -> startGame());
    }

    @Override
    public void update() {
        SwingUtilities.invokeLater(() -> view.getBtnStart().requestFocusInWindow());
    }

    private void startGame() {
        final Localizer localizer = Localizer.getInstance();
        final GameType format = view.getSelectedFormat();
        final Deck deck = view.getDeckChooser().getDeck();

        if (deck == null) {
            FOptionPane.showErrorDialog(localizer.getMessage("lblNoDeckSelected"), localizer.getMessage("lblNoDeck"));
            return;
        }

        if (FModel.getPreferences().getPrefBoolean(FPref.ENFORCE_DECK_LEGALITY)) {
            final String errorMessage = format.getDeckFormat().getDeckConformanceProblem(deck);
            if (errorMessage != null) {
                FOptionPane.showErrorDialog(localizer.getMessage("lblInvalidDeckDesc").replace("%n", errorMessage),
                        localizer.getMessage("lblInvalidDeck"));
                return;
            }
        }

        view.getDeckChooser().saveState();

        SwingUtilities.invokeLater(() -> {
            SOverlayUtils.startGameOverlay();
            SOverlayUtils.showOverlay();
        });

        //Constructed is the plain game, anything else is played as that variant
        final Set<GameType> variants = format == GameType.Constructed
                ? EnumSet.noneOf(GameType.class) : EnumSet.of(format);

        final int opponents = view.getOpponentCount();
        final List<RegisteredPlayer> players = new ArrayList<>();
        final RegisteredPlayer human = variants.isEmpty() ? new RegisteredPlayer(deck)
                : RegisteredPlayer.forVariants(opponents + 1, variants, deck, null, false, null, null);
        human.setPlayer(GamePlayerUtil.getGuiPlayer());
        players.add(human);
        players.addAll(GoldfishOpponent.register(variants, opponents));

        //a goldfish game is a single game: there is nothing to sideboard against
        final GameRules rules = new GameRules(GameType.Goldfish);
        rules.setGamesPerMatch(1);
        rules.setManaBurn(FModel.getPreferences().getPrefBoolean(FPref.LEGACY_MANABURN));
        rules.setOrderCombatants(FModel.getPreferences().getPrefBoolean(FPref.LEGACY_ORDER_COMBATANTS));
        rules.setUseGrayText(FModel.getPreferences().getPrefBoolean(FPref.UI_GRAY_INACTIVE_TEXT));

        final HostedMatch hostedMatch = GuiBase.getInterface().hostMatch();
        hostedMatch.setStartGameHook(() -> hostedMatch.getGame().getPlayers().stream()
                .filter(p -> p.getRegisteredPlayer() == human)
                .forEach(GoldfishOpponent::preventOpponentDamage));
        hostedMatch.startMatch(rules, variants, players, human, GuiBase.getInterface().getNewGuiGame());

        SwingUtilities.invokeLater(SOverlayUtils::hideOverlay);
    }
}
