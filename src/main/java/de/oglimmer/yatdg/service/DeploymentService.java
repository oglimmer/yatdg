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
