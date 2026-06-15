package de.oglimmer.yatdg.dto;

import de.oglimmer.yatdg.domain.*;

import java.util.ArrayList;
import java.util.List;

public record GameStateDto(
        String gameId,
        int turnNo,
        int maxTurns,
        String phase,
        List<FieldDto> fields,
        List<UnitDto> units,
        List<UnitDto> handUnits,
        boolean enableEndTurn,
        String helpText,
        String winnerPlayerId,
        String selectedUnitId,
        int myScore,
        int opponentScore
) {
    private static final int MAX_TURNS = 10;

    public static GameStateDto from(Game game, Player viewer) {
        Board board = game.getBoard();
        List<FieldDto> fieldDtos = new ArrayList<>();
        for (Field f : board.getAllFields()) {
            String color = fieldColor(f);
            boolean selectable = false;
            if (game.getPhase() == GamePhase.DEPLOYING && viewer != null && !viewer.isDone()) {
                selectable = isFieldSelectable(f, viewer, game);
            }
            fieldDtos.add(new FieldDto(
                    f.getCoordinate().x(), f.getCoordinate().y(),
                    f.getType().name(), color, selectable));
        }

        List<UnitDto> boardUnits = new ArrayList<>();
        List<UnitDto> handUnits = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p == null) continue;
            for (Unit u : p.getUnits()) {
                String unitColor = p.getIndex() == 0 ? "#DAA520" : "#8B4513";
                if (u.getArea() == Area.BOARD) {
                    boardUnits.add(unitDto(u, u.getPosition().x(), u.getPosition().y(),
                            unitColor, false, "BOARD"));
                } else if (u.getArea() == Area.HAND && viewer != null && p.getId().equals(viewer.getId())) {
                    boolean sel = game.getPhase() == GamePhase.DEPLOYING && !viewer.isDone()
                            && u.getNextPoint() == null
                            && hasValidDeployField(u, viewer, game);
                    String area = u.getNextPoint() != null ? "QUEUED" : "HAND";
                    handUnits.add(unitDto(u, 0, 0, unitColor, sel, area));
                    if (u.getNextPoint() != null) {
                        boardUnits.add(unitDto(u, u.getNextPoint().x(), u.getNextPoint().y(),
                                unitColor, false, "QUEUED"));
                    }
                }
            }
        }

        boolean enableEndTurn = game.getPhase() == GamePhase.DEPLOYING
                && viewer != null && !viewer.isDone();

        String helpText = buildHelpText(game, viewer);

        String selectedUnitId = viewer != null ? viewer.getSelectedUnitId() : null;

        int myScore = viewer != null ? viewer.getScore() : 0;
        int opponentScore = 0;
        if (viewer != null) {
            Player opp = game.getOpponent(viewer.getIndex());
            if (opp != null) opponentScore = opp.getScore();
        }

        return new GameStateDto(game.getId(), game.getTurnNo(), MAX_TURNS, game.getPhase().name(),
                fieldDtos, boardUnits, handUnits, enableEndTurn, helpText, game.getWinnerPlayerId(),
                selectedUnitId, myScore, opponentScore);
    }

    private static UnitDto unitDto(Unit u, int x, int y, String color, boolean sel, String area) {
        UnitType t = u.getType();
        String rangeStr = t.getRange() == Integer.MAX_VALUE ? "unlimited" : String.valueOf(t.getRange());
        String deploy = t.isMainroadOnly() ? "Main road only (from round 2)"
                                           : "Any deploy field";
        return new UnitDto(u.getId(), x, y, t.name(), u.getHp(), t.getMaxHp(),
                color, sel, area, t.getMeleeAttack(), t.getRangedAttack(),
                t.getRange() == Integer.MAX_VALUE ? -1 : t.getRange(), deploy);
    }

    private static boolean hasValidDeployField(Unit unit, Player viewer, Game game) {
        for (Field f : game.getBoard().getDeployFields(viewer.getIndex())) {
            if (unit.getType().isMainroadOnly() && f.getDeployType() != DeployType.MAINROAD) continue;
            if (f.getDeployType() == DeployType.MAINROAD && game.getTurnNo() < 1) continue;
            boolean occupied = viewer.getUnits().stream()
                    .anyMatch(u -> u.getNextPoint() != null && u.getNextPoint().equals(f.getCoordinate()));
            if (!occupied) return true;
        }
        return false;
    }

    private static boolean isFieldSelectable(Field f, Player viewer, Game game) {
        if (f.getType() != FieldType.DEPLOY) return false;
        if (f.getOwnerIndex() != viewer.getIndex()) return false;
        if (viewer.getSelectedUnitId() == null) return false;

        Unit selected = viewer.getUnitById(viewer.getSelectedUnitId());
        if (selected == null) return false;

        // Check deploy type restrictions
        if (selected.getType().isMainroadOnly() && f.getDeployType() != DeployType.MAINROAD) return false;
        if (f.getDeployType() == DeployType.MAINROAD && game.getTurnNo() < 1) return false;

        // Check no unit already deployed to this field this turn
        for (Unit u : viewer.getUnits()) {
            if (u.getNextPoint() != null && u.getNextPoint().equals(f.getCoordinate())) return false;
        }

        return true;
    }

    private static String fieldColor(Field f) {
        return switch (f.getType()) {
            case GRASS -> "#228B22";
            case CASTLE -> "#000000";
            case STREET -> f.getOwnerIndex() == 0 ? "#CD5C5C" : "#FF8C00";
            case DEPLOY -> f.getOwnerIndex() == 0 ? "#CD5C5C" : "#FF8C00";
        };
    }

    private static String buildHelpText(Game game, Player viewer) {
        if (game.getPhase() == GamePhase.WAITING_FOR_PLAYERS) {
            return "Waiting for opponent to join...";
        }
        if (game.getPhase() == GamePhase.FINISHED) {
            // The castle decides the game — score is only a secondary stat.
            String result;
            if (game.getWinnerPlayerId() == null) {
                result = "It's a tie — neither player held the castle outright.";
            } else if (viewer != null && game.getWinnerPlayerId().equals(viewer.getId())) {
                result = "You win — you held the castle at the end!";
            } else {
                result = "You lose — your opponent held the castle at the end.";
            }
            if (viewer != null) {
                Player opp = game.getOpponent(viewer.getIndex());
                result += " (Score: " + viewer.getScore() + " vs " + (opp != null ? opp.getScore() : 0) + ")";
            }
            return result;
        }
        String roundInfo = "Round " + (game.getTurnNo() + 1) + " of " + MAX_TURNS;
        if (game.getPhase() == GamePhase.PROCESSING) {
            return roundInfo + " — Processing...";
        }
        if (viewer != null && viewer.isDone()) {
            return roundInfo + " — Waiting for opponent...";
        }
        return roundInfo + " — Deploy units, then end your turn.";
    }
}
