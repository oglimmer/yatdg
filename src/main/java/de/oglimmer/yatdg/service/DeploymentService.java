package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import org.springframework.stereotype.Service;

@Service
public class DeploymentService {

    /**
     * Handles a select action — either selecting a hand unit or deploying to a field.
     */
    public void handleSelect(Game game, Player player, String uiElementId) {
        if (uiElementId.startsWith("field_")) {
            handleFieldSelect(game, player, uiElementId);
        } else {
            handleUnitSelect(player, uiElementId);
        }
    }

    /**
     * Atomically queue a hand unit for deployment to a deploy field, validating all rules.
     * Used by the MCP integration where deployment is a single action rather than the
     * UI's two-click select/place flow. Throws {@link IllegalArgumentException} with a
     * human-readable message when the deployment is not allowed.
     */
    public void deployUnit(Game game, Player player, String unitId, HexCoordinate coord) {
        Unit unit = player.getUnitById(unitId);
        if (unit == null) {
            throw new IllegalArgumentException("No unit with id '" + unitId + "' belongs to you");
        }
        if (unit.getArea() != Area.HAND) {
            throw new IllegalArgumentException("Unit '" + unitId + "' is not in your hand");
        }
        if (unit.getNextPoint() != null) {
            throw new IllegalArgumentException("Unit '" + unitId + "' is already queued to deploy at "
                    + unit.getNextPoint() + "; clear it first");
        }

        Field field = game.getBoard().getField(coord);
        if (field == null || field.getType() != FieldType.DEPLOY) {
            throw new IllegalArgumentException("No deploy field at " + coord);
        }
        if (field.getOwnerIndex() != player.getIndex()) {
            throw new IllegalArgumentException("Deploy field " + coord + " does not belong to you");
        }
        if (unit.getType().isMainroadOnly() && field.getDeployType() != DeployType.MAINROAD) {
            throw new IllegalArgumentException(unit.getType() + " can only be deployed on a MAINROAD deploy field");
        }
        if (field.getDeployType() == DeployType.MAINROAD && game.getTurnNo() < 1) {
            throw new IllegalArgumentException("The MAINROAD deploy field is only available from round 2 onwards");
        }
        for (Unit u : player.getUnits()) {
            if (u.getNextPoint() != null && u.getNextPoint().equals(coord)) {
                throw new IllegalArgumentException("Another unit is already queued to deploy at " + coord);
            }
        }

        unit.setNextPoint(coord);
        player.setSelectedUnitId(null);
    }

    /**
     * Cancel a queued (but not yet processed) deployment for a unit, returning it to the hand pool.
     */
    public void clearDeployment(Player player, String unitId) {
        Unit unit = player.getUnitById(unitId);
        if (unit == null) {
            throw new IllegalArgumentException("No unit with id '" + unitId + "' belongs to you");
        }
        if (unit.getNextPoint() == null) {
            throw new IllegalArgumentException("Unit '" + unitId + "' has no queued deployment to clear");
        }
        unit.setNextPoint(null);
    }

    private void handleUnitSelect(Player player, String unitId) {
        // Toggle selection
        if (unitId.equals(player.getSelectedUnitId())) {
            player.setSelectedUnitId(null);
        } else {
            Unit unit = player.getUnitById(unitId);
            if (unit != null && unit.getArea() == Area.HAND) {
                player.setSelectedUnitId(unitId);
            }
        }
    }

    private void handleFieldSelect(Game game, Player player, String fieldId) {
        if (player.getSelectedUnitId() == null) return;

        // Parse field_x_y
        String[] parts = fieldId.split("_");
        int x = Integer.parseInt(parts[1]);
        int y = Integer.parseInt(parts[2]);
        HexCoordinate coord = new HexCoordinate(x, y);
        Field field = game.getBoard().getField(coord);

        if (field == null || field.getType() != FieldType.DEPLOY) return;
        if (field.getOwnerIndex() != player.getIndex()) return;

        Unit selected = player.getUnitById(player.getSelectedUnitId());
        if (selected == null || selected.getArea() != Area.HAND) return;

        // Validate deploy type
        if (selected.getType().isMainroadOnly() && field.getDeployType() != DeployType.MAINROAD) return;
        if (field.getDeployType() == DeployType.MAINROAD && game.getTurnNo() < 1) return;

        // Check no other unit already deploying to this field
        for (Unit u : player.getUnits()) {
            if (u.getNextPoint() != null && u.getNextPoint().equals(coord)) return;
        }

        // Deploy
        selected.setNextPoint(coord);
        player.setSelectedUnitId(null);
    }
}
