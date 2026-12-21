package forge.ai;

import java.util.List;

import forge.LobbyPlayer;
import forge.game.Game;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/**
 * Controller for the inert opponent of a goldfish game: it keeps its opening
 * hand, never plays a land or a spell, and never attacks or blocks.
 *
 * Everything else (mandatory triggers, forced choices, discarding to hand size)
 * still falls through to the regular AI, so the rules are enforced normally.
 */
public class PlayerControllerGoldfish extends PlayerControllerAi {

    public PlayerControllerGoldfish(Game game, Player p, LobbyPlayer lp) {
        super(game, p, lp);
    }

    @Override
    public boolean mulliganKeepHand(Player firstPlayer, int cardsToReturn) {
        return true;
    }

    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        return null; // always pass priority
    }

    @Override
    public void declareAttackers(Player attacker, Combat combat) {
        // Declaring nothing is normally legal. If something forces the goldfish to attack, the
        // phase handler would reject an empty declaration and ask again forever, so hand over to
        // the AI to work out a legal attack instead.
        if (!CombatUtil.validateAttackers(combat)) {
            super.declareAttackers(attacker, combat);
        }
    }

    @Override
    public void declareBlockers(Player defender, Combat combat) {
    }
}
