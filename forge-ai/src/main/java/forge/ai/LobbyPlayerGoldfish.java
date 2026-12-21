package forge.ai;

import forge.game.Game;
import forge.game.player.Player;
import forge.game.player.PlayerController;

/**
 * The opponent seat of a goldfish game. Behaves like an AI player as far as the
 * engine is concerned, but is piloted by {@link PlayerControllerGoldfish}, which
 * does nothing on its own turns.
 */
public class LobbyPlayerGoldfish extends LobbyPlayerAi {

    public LobbyPlayerGoldfish(String name) {
        super(name, null);
        setAiProfile("Default");
    }

    @Override
    public PlayerController createMindSlaveController(Player master, Player slave) {
        return new PlayerControllerGoldfish(slave.getGame(), slave, this);
    }

    @Override
    public Player createIngamePlayer(Game game, final int id) {
        Player goldfish = new Player(getName(), game, id);
        goldfish.setFirstController(new PlayerControllerGoldfish(game, goldfish, this));
        return goldfish;
    }
}
