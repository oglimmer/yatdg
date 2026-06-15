package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure deployment policy for a computer-controlled player. Given the current
 * game state it returns the units to queue this deploy phase (at most one per
 * deploy field, since the engine allows one deployment per field per turn).
 *
 * <p>The policy is grounded in the actual engine rules, which differ from the
 * folklore "strategy spec":
 * <ul>
 *   <li><b>Winning = occupying the castle (9,4) when the game ends.</b> Score
 *       (kills + per-turn castle bonus) is cosmetic; only castle occupancy at
 *       game end decides the winner. So everything serves "put a durable unit
 *       on the castle and keep one on it."</li>
 *   <li>Units move all the way until blocked in a single processed turn, so a
 *       Swordman queued on MAINROAD reaches the castle the same turn.</li>
 *   <li>The DEADENDROAD never reaches the castle (its bridge feeds into the
 *       enemy-owned main road, which this player can't traverse). A unit sent
 *       there stops next to the <i>enemy</i> spawn corridor. It is therefore a
 *       ranged harassment camp, never a flank to the castle.</li>
 *   <li>Combat targeting and damage are engine-controlled and random, so the
 *       bot cannot focus-fire; its only lever is what it deploys and where.</li>
 * </ul>
 */
@Service
public class AiStrategy {

    /** A unit queued onto a deploy field. */
    public record Decision(String unitId, HexCoordinate field) {}

    /** HP at or above which a Swordman is considered a healthy castle anchor. */
    private static final int HEALTHY_ANCHOR_HP = 20;

    public List<Decision> decideDeployments(Game game, Player me) {
        List<Decision> decisions = new ArrayList<>();
        HexCoordinate castle = game.getBoard().getCastle().getCoordinate();

        Field mainRoad = deployField(game, me, DeployType.MAINROAD);
        Field deadEnd = deployField(game, me, DeployType.DEADENDROAD);

        // Units still in hand, consumed as we assign them so we never queue the
        // same unit to two fields.
        List<Unit> available = new ArrayList<>(me.getHandUnits());

        // --- MAINROAD: the castle lane. Only usable from turn 1 onward. ---
        if (mainRoad != null && game.getTurnNo() >= 1) {
            Unit mainPick;
            if (!hasHealthyAnchor(me, castle) && has(available, UnitType.SWORDMAN)) {
                // Seize or relieve the castle with a fresh tank.
                mainPick = take(available, UnitType.SWORDMAN);
            } else {
                // Castle is anchored (or we have no tank): reinforce the lane
                // with ranged fire to defend the holder, Archer first for its
                // durability and range.
                mainPick = takeFirst(available, UnitType.ARCHER, UnitType.WIZARD,
                        UnitType.RAM, UnitType.SWORDMAN);
            }
            if (mainPick != null) {
                decisions.add(new Decision(mainPick.getId(), mainRoad.getCoordinate()));
            }
        }

        // --- DEADENDROAD: ranged camp near the enemy spawn. Ranged only
        // (Swordman is main-road-only and would be rejected anyway). Prefer the
        // Wizard, whose unlimited range lets it snipe from the camp; otherwise
        // spend a Ram, and only spend an Archer here if nothing else is left. ---
        if (deadEnd != null) {
            Unit deadPick = takeFirst(available, UnitType.WIZARD, UnitType.RAM, UnitType.ARCHER);
            if (deadPick != null) {
                decisions.add(new Decision(deadPick.getId(), deadEnd.getCoordinate()));
            }
        }

        return decisions;
    }

    /** True if a Swordman of ours with healthy HP is sitting on the castle. */
    private boolean hasHealthyAnchor(Player me, HexCoordinate castle) {
        return me.getBoardUnits().stream().anyMatch(u ->
                u.getType() == UnitType.SWORDMAN
                        && u.getHp() >= HEALTHY_ANCHOR_HP
                        && castle.equals(u.getPosition()));
    }

    private Field deployField(Game game, Player me, DeployType deployType) {
        return game.getBoard().getDeployFields(me.getIndex()).stream()
                .filter(f -> f.getDeployType() == deployType)
                .findFirst()
                .orElse(null);
    }

    private boolean has(List<Unit> units, UnitType type) {
        return units.stream().anyMatch(u -> u.getType() == type);
    }

    /** Remove and return the first unit of the given type, or null. */
    private Unit take(List<Unit> units, UnitType type) {
        for (int i = 0; i < units.size(); i++) {
            if (units.get(i).getType() == type) {
                return units.remove(i);
            }
        }
        return null;
    }

    /** Remove and return the first unit matching the type preference order, or null. */
    private Unit takeFirst(List<Unit> units, UnitType... preference) {
        for (UnitType type : preference) {
            Unit u = take(units, type);
            if (u != null) return u;
        }
        return null;
    }
}
