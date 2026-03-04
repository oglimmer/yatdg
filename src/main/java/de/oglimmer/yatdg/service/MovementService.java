package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class MovementService {

    /**
     * Move all board units one step forward along their road.
     * Returns true if any unit moved.
     */
    public boolean moveAllUnits(Game game) {
        boolean anyMoved = false;
        for (Player p : game.getPlayers()) {
            for (Unit u : p.getBoardUnits()) {
                if (moveUnit(game, u)) {
                    anyMoved = true;
                }
            }
        }
        return anyMoved;
    }

    private boolean moveUnit(Game game, Unit unit) {
        Board board = game.getBoard();
        List<Field> neighbors = board.getNeighbors(unit.getPosition());

        for (Field neighbor : neighbors) {
            HexCoordinate nc = neighbor.getCoordinate();

            // Must be traversable by this player
            if (!neighbor.isTraversableBy(unit.getOwnerIndex())) continue;

            // No backtracking
            if (unit.getPointHistory().contains(nc)) continue;
            if (nc.equals(unit.getPosition())) continue;

            // No stacking with friendly unit
            if (isOccupiedByFriendly(game, nc, unit.getOwnerIndex())) continue;

            // Valid move
            unit.moveTo(nc);
            return true;
        }
        return false;
    }

    /**
     * Place deployed units onto the board. Handle collision by pushing one back.
     */
    public void placeDeployedUnits(Game game) {
        for (Player p : game.getPlayers()) {
            for (Unit u : p.getUnits()) {
                if (u.getNextPoint() != null && u.getArea() == Area.HAND) {
                    u.moveTo(u.getNextPoint());
                    u.setArea(Area.BOARD);
                    u.setNextPoint(null);

                    // Check for friendly collision on same deploy field
                    resolveDeployCollision(game, p, u);
                }
            }
        }
    }

    private void resolveDeployCollision(Game game, Player player, Unit justPlaced) {
        for (Unit other : player.getBoardUnits()) {
            if (other.getId().equals(justPlaced.getId())) continue;
            if (other.getPosition().equals(justPlaced.getPosition())) {
                // Push the other unit backward one step if possible
                pushBackward(game, other);
                break;
            }
        }
    }

    private void pushBackward(Game game, Unit unit) {
        Board board = game.getBoard();
        List<Field> neighbors = board.getNeighbors(unit.getPosition());
        for (Field neighbor : neighbors) {
            if (neighbor.isTraversableBy(unit.getOwnerIndex())
                    && !isOccupiedByFriendly(game, neighbor.getCoordinate(), unit.getOwnerIndex())) {
                unit.setPosition(neighbor.getCoordinate());
                return;
            }
        }
    }

    private boolean isOccupiedByFriendly(Game game, HexCoordinate coord, int playerIndex) {
        Player p = game.getPlayer(playerIndex);
        for (Unit u : p.getBoardUnits()) {
            if (u.getPosition().equals(coord)) return true;
        }
        return false;
    }
}
