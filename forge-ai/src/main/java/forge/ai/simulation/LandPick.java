package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;

import forge.card.MagicColor;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/** Which land to search for: the one with which the most of the hand can be cast, cheap spells first. */
public final class LandPick {
    /** More than the colours of a land are worth: a spell a turn earlier. */
    private static final double NOW = 1;

    private LandPick() {
    }

    /** The best of the lands for the AI's hand and commanders, or null if they are all the same to it or the deck has no plan. */
    public static Card forHand(final Player ai, final List<Card> lands) {
        if (PlayPoints.of(ai) == null) {
            return null;
        }
        final List<Card> spells = new ArrayList<>();
        final List<Byte> mana = new ArrayList<>();
        final List<Byte> untapped = new ArrayList<>(); // what can still be used in this turn
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.isLand()) {
                mana.add(OpeningHand.producedColors(c));
            } else {
                spells.add(c);
            }
        }
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!c.getManaAbilities().isEmpty()) {
                mana.add(OpeningHand.producedColors(c));
                if (c.isUntapped()) {
                    untapped.add(OpeningHand.producedColors(c));
                }
            }
        }
        spells.addAll(ai.getCommanders());
        Card best = null;
        double bestScore = 0;
        double worstScore = Double.MAX_VALUE;
        for (final Card land : lands) {
            if (!land.isLand()) {
                return null;
            }
            mana.add(OpeningHand.producedColors(land));
            double score = 0.01 * Integer.bitCount(mana.get(mana.size() - 1) & MagicColor.ALL_COLORS);
            for (final Card spell : spells) {
                score += canPay(spell, mana) ? 1.0 / (1 + spell.getCMC()) : 0;
            }
            mana.remove(mana.size() - 1);
            if (ai.getGame().getPhaseHandler().isPlayerTurn(ai) && !entersTapped(land)) {
                untapped.add(OpeningHand.producedColors(land));
                final boolean now = spells.stream().anyMatch(c -> c.getCMC() == untapped.size() && !c.isInstant() && canPay(c, untapped));
                untapped.remove(untapped.size() - 1);
                score += now ? NOW : 0;
            }
            worstScore = Math.min(worstScore, score);
            if (best == null || score > bestScore) {
                best = land;
                bestScore = score;
            }
        }
        return bestScore > worstScore ? best : null;
    }

    /** Whether the land always enters tapped (Raffine's Tower), and not only if no life is paid (Watery Grave). */
    private static boolean entersTapped(final Card land) {
        return land.getReplacementEffects().stream().anyMatch(r -> "Card.Self".equals(r.getParam("ValidCard"))
                && "Battlefield".equals(r.getParam("Destination")) && r.ensureAbility() != null
                && r.ensureAbility().getApi() == ApiType.Tap && !r.ensureAbility().hasParam("UnlessCost"));
    }

    /** Whether each colour of the cost has a source of its own, as far as the number of its symbols goes. */
    private static boolean canPay(final Card spell, final List<Byte> mana) {
        final byte need = spell.getManaCost().getColorProfile();
        int colours = 0;
        for (final byte colour : MagicColor.WUBRG) {
            if ((need & colour) != 0) {
                colours++;
                if (mana.stream().noneMatch(m -> (m & colour) != 0)) {
                    return false;
                }
            }
        }
        return mana.stream().filter(m -> (m & need) != 0).count() >= colours;
    }
}
