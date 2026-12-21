package forge.view;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import forge.GuiDesktop;
import forge.gamemodes.match.HostedMatch;
import forge.localinstance.skin.FSkinProp;
import forge.sound.IAudioClip;
import forge.sound.IAudioMusic;
import forge.util.FSerializableFunction;

/**
 * GUI interface for playing on the console. There is no event dispatch thread: everything runs
 * inline on the game thread, which is also the one reading the player's answers.
 */
public class GuiConsole extends GuiDesktop {
    private ConsoleGuiGame gui;

    /** The match UI that also answers the dialogs opened outside a match UI. */
    public void setGui(final ConsoleGuiGame gui) {
        this.gui = gui;
    }

    @Override public void invokeInEdtLater(final Runnable proc) { proc.run(); }
    @Override public void invokeInEdtAndWait(final Runnable proc) { proc.run(); }
    @Override public boolean isGuiThread() { return false; }

    @Override public HostedMatch hostMatch() { return new HostedMatch(); }
    @Override public ConsoleGuiGame getNewGuiGame() { return gui; }

    @Override public IAudioClip createAudioClip(final String filename) { return null; }
    @Override public IAudioMusic createAudioMusic(final String filename) { return null; }
    @Override public void startAltSoundSystem(final String filename, final boolean isSynchronized) { }

    @Override
    public void showBugReportDialog(final String title, final String text, final boolean showExitAppBtn) {
        System.out.println(title + "\n" + text);
    }

    @Override
    public int showOptionDialog(final String message, final String title, final FSkinProp icon, final List<String> options, final int defaultOption) {
        return gui == null ? super.showOptionDialog(message, title, icon, options, defaultOption)
                : gui.showOptionDialog(message, title, icon, options, defaultOption);
    }

    @Override
    public String showInputDialog(final String message, final String title, final FSkinProp icon, final String initialInput, final List<String> inputOptions, final boolean isNumeric) {
        return gui == null ? super.showInputDialog(message, title, icon, initialInput, inputOptions, isNumeric)
                : gui.showInputDialog(message, title, icon, initialInput, inputOptions, isNumeric);
    }

    @Override
    public <T> List<T> getChoices(final String message, final int min, final int max, final Collection<T> choices, final Collection<T> selected, final FSerializableFunction<T, String> display) {
        return gui.getChoices(message, min, max, new ArrayList<>(choices), selected == null ? null : new ArrayList<>(selected), display);
    }

    @Override
    public <T> List<T> order(final String title, final String top, final int remainingObjectsMin, final int remainingObjectsMax, final List<T> sourceChoices, final List<T> destChoices) {
        return gui.order(title, top, remainingObjectsMin, remainingObjectsMax, sourceChoices, destChoices, null, false, false).ordered();
    }
}
