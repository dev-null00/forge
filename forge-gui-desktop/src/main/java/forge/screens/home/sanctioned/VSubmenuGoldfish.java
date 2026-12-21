package forge.screens.home.sanctioned;

import java.awt.Font;
import java.util.EnumMap;
import java.util.Map;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;

import forge.deck.DeckType;
import forge.deckchooser.FDeckChooser;
import forge.game.GameType;
import forge.gui.framework.DragCell;
import forge.gui.framework.DragTab;
import forge.gui.framework.EDocID;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.screens.home.EMenuGroup;
import forge.screens.home.IVSubmenu;
import forge.screens.home.LblHeader;
import forge.screens.home.StartButton;
import forge.screens.home.VHomeUI;
import forge.screens.home.VHomeUI.PnlDisplay;
import forge.toolbox.FComboBoxWrapper;
import forge.toolbox.FLabel;
import forge.toolbox.FSkin;
import forge.util.Localizer;
import net.miginfocom.swing.MigLayout;

/**
 * Assembles Swing components of the goldfish submenu singleton.
 *
 * <br><br><i>(V at beginning of class name denotes a view class.)</i>
 */
public enum VSubmenuGoldfish implements IVSubmenu<CSubmenuGoldfish> {
    SINGLETON_INSTANCE;

    private static final int MAX_OPPONENTS = 7; // an 8 player table, as in the Constructed lobby

    /**
     * The deck formats you can goldfish, in the order they appear in the picker. A method rather
     * than a static field because an enum's constructor cannot read its own statics.
     */
    private static GameType[] formats() {
        return new GameType[] {
            GameType.Constructed, GameType.Commander, GameType.Oathbreaker, GameType.TinyLeaders, GameType.Brawl
        };
    }

    private final Localizer localizer = Localizer.getInstance();

    // Fields used with interface IVDoc
    private DragCell parentCell;
    private final DragTab tab = new DragTab(localizer.getMessage("lblGoldfishMode"));

    private final LblHeader lblTitle = new LblHeader(localizer.getMessage("lblHeaderGoldfishMode"));

    private final JPanel pnlStart = new JPanel();
    private final StartButton btnStart = new StartButton();

    private final JPanel pnlFormat = new JPanel();
    private final FComboBoxWrapper<GameType> cbxFormat = new FComboBoxWrapper<>();
    private final FComboBoxWrapper<Integer> cbxOpponents = new FComboBoxWrapper<>();
    private final Map<GameType, FDeckChooser> deckChoosers = new EnumMap<>(GameType.class);

    private final JLabel lblInfo = new FLabel.Builder()
            .fontAlign(SwingConstants.LEFT).fontSize(16).fontStyle(Font.BOLD)
            .text(localizer.getMessage("lblGoldfishSelectDeck")).build();

    private final FLabel lblDir1 = new FLabel.Builder()
            .text(localizer.getMessage("lblGoldfishDir1")).fontSize(12).build();
    private final FLabel lblDir2 = new FLabel.Builder()
            .text(localizer.getMessage("lblGoldfishDir2")).fontSize(12).build();
    private final FLabel lblDir3 = new FLabel.Builder()
            .text(localizer.getMessage("lblGoldfishDir3")).fontSize(12).build();

    VSubmenuGoldfish() {
        lblTitle.setBackground(FSkin.getColor(FSkin.Colors.CLR_THEME2));

        for (final GameType format : formats()) {
            cbxFormat.addItem(format);
        }
        cbxFormat.setSelectedItem(restoreSavedFormat());
        cbxFormat.addActionListener(e -> formatChanged());

        for (int i = 1; i <= MAX_OPPONENTS; i++) {
            cbxOpponents.addItem(i);
        }
        cbxOpponents.setSelectedItem(FModel.getPreferences().getPrefInt(FPref.GOLDFISH_OPPONENTS));
        cbxOpponents.addActionListener(e -> {
            FModel.getPreferences().setPref(FPref.GOLDFISH_OPPONENTS, String.valueOf(getOpponentCount()));
            FModel.getPreferences().save();
        });

        pnlFormat.setLayout(new MigLayout("insets 0, gap 0"));
        pnlFormat.setOpaque(false);
        pnlFormat.add(new FLabel.Builder().text(localizer.getMessage("lblGoldfishFormat")).fontSize(12).build(),
                "h 30px!, gapright 6px");
        cbxFormat.addTo(pnlFormat, "w 250px!, h 30px!");
        pnlFormat.add(new FLabel.Builder().text(localizer.getMessage("lblGoldfishOpponents")).fontSize(12).build(),
                "h 30px!, gapleft 20px, gapright 6px");
        cbxOpponents.addTo(pnlFormat, "w 70px!, h 30px!");

        pnlStart.setLayout(new MigLayout("insets 0, gap 0, wrap 2"));
        pnlStart.setOpaque(false);
        pnlStart.add(btnStart);
    }

    private static GameType restoreSavedFormat() {
        final GameType saved = GameType.smartValueOf(FModel.getPreferences().getPref(FPref.GOLDFISH_GAME_TYPE));
        for (final GameType format : formats()) {
            if (format == saved) {
                return format;
            }
        }
        return GameType.Constructed;
    }

    public GameType getSelectedFormat() {
        final GameType format = cbxFormat.getSelectedItem();
        return format == null ? GameType.Constructed : format;
    }

    public int getOpponentCount() {
        final Integer count = cbxOpponents.getSelectedItem();
        return count == null ? 1 : count;
    }

    /** The chooser for the format currently picked. */
    public FDeckChooser getDeckChooser() {
        return deckChoosers.computeIfAbsent(getSelectedFormat(), format -> {
            //everything but Constructed is a commander-style format, which has its own deck list
            final boolean forCommander = format != GameType.Constructed;
            final FDeckChooser chooser = new FDeckChooser(null, false, format, forCommander);
            chooser.initialize(deckStatePref(format),
                    forCommander ? DeckType.COMMANDER_DECK : DeckType.PRECONSTRUCTED_DECK);
            return chooser;
        });
    }

    private static FPref deckStatePref(final GameType format) {
        return switch (format) {
            case Commander -> FPref.GOLDFISH_COMMANDER_DECK_STATE;
            case Oathbreaker -> FPref.GOLDFISH_OATHBREAKER_DECK_STATE;
            case TinyLeaders -> FPref.GOLDFISH_TINY_LEADERS_DECK_STATE;
            case Brawl -> FPref.GOLDFISH_BRAWL_DECK_STATE;
            default -> FPref.GOLDFISH_DECK_STATE;
        };
    }

    private void formatChanged() {
        FModel.getPreferences().setPref(FPref.GOLDFISH_GAME_TYPE, getSelectedFormat().name());
        FModel.getPreferences().save();
        populate();
    }

    public JButton getBtnStart() {
        return btnStart;
    }

    /////////////////////////////////////
    //========== Overridden from IVSubmenu

    @Override
    public EMenuGroup getGroupEnum() {
        return EMenuGroup.SANCTIONED;
    }

    @Override
    public String getMenuTitle() {
        return localizer.getMessage("lblGoldfishMode");
    }

    @Override
    public EDocID getItemEnum() {
        return EDocID.HOME_GOLDFISH;
    }

    @Override
    public void populate() {
        final PnlDisplay pnlDisplay = VHomeUI.SINGLETON_INSTANCE.getPnlDisplay();
        pnlDisplay.removeAll();
        pnlDisplay.setLayout(new MigLayout("insets 0, gap 0, wrap, ax right"));
        pnlDisplay.add(lblTitle, "w 80%!, h 40px!, gap 0 0 15px 15px, ax right");

        pnlDisplay.add(lblInfo, "w 80%!, h 30px!, gap 0 10% 20px 5px");
        pnlDisplay.add(lblDir1, "w 80%!, gap 0 10% 0 5px");
        pnlDisplay.add(lblDir2, "w 80%!, gap 0 10% 0 5px");
        pnlDisplay.add(lblDir3, "w 80%!, gap 0 10% 0 15px");

        pnlDisplay.add(pnlFormat, "w 80%!, gap 0 10% 0 10px");

        final FDeckChooser deckChooser = getDeckChooser();
        deckChooser.populate();
        pnlDisplay.add(deckChooser, "w 80%!, gap 0 10% 0 0, pushy, growy");

        pnlDisplay.add(pnlStart, "gap 0 10% 50px 50px, ax center");

        pnlDisplay.repaint();
        pnlDisplay.revalidate();
    }

    /////////////////////////////////////
    //========== Overridden from IVDoc

    @Override
    public EDocID getDocumentID() {
        return EDocID.HOME_GOLDFISH;
    }

    @Override
    public DragTab getTabLabel() {
        return tab;
    }

    @Override
    public void setParentCell(final DragCell cell0) {
        this.parentCell = cell0;
    }

    @Override
    public DragCell getParentCell() {
        return parentCell;
    }

    @Override
    public CSubmenuGoldfish getLayoutControl() {
        return CSubmenuGoldfish.SINGLETON_INSTANCE;
    }
}
