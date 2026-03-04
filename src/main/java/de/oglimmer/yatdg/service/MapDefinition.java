package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;

/**
 * Builds the 19x9 hex board with 3 roads, matching the original DefaultMap.
 */
public final class MapDefinition {

    private MapDefinition() {}

    public static Board createBoard() {
        Board board = new Board();

        // Deploy fields
        board.addField(new Field(new HexCoordinate(0, 4), FieldType.DEPLOY, 0, DeployType.MAINROAD));
        board.addField(new Field(new HexCoordinate(18, 4), FieldType.DEPLOY, 1, DeployType.MAINROAD));
        board.addField(new Field(new HexCoordinate(0, 7), FieldType.DEPLOY, 0, DeployType.DEADENDROAD));
        board.addField(new Field(new HexCoordinate(18, 1), FieldType.DEPLOY, 1, DeployType.DEADENDROAD));

        // Castle
        board.addField(new Field(new HexCoordinate(9, 4), FieldType.CASTLE));

        // Main road (y=4): Player 0 owns x=1..8, Player 1 owns x=10..17
        for (int x = 1; x <= 8; x++) {
            board.addField(new Field(new HexCoordinate(x, 4), FieldType.STREET, 0));
        }
        for (int x = 10; x <= 17; x++) {
            board.addField(new Field(new HexCoordinate(x, 4), FieldType.STREET, 1));
        }

        // Road B — Player 0's dead-end road (y=7, x=1..15) + bridge up to main road
        for (int x = 1; x <= 15; x++) {
            board.addField(new Field(new HexCoordinate(x, 7), FieldType.STREET, 0));
        }
        board.addField(new Field(new HexCoordinate(16, 6), FieldType.STREET, 0));
        board.addField(new Field(new HexCoordinate(16, 5), FieldType.STREET, 0));

        // Road A — Player 1's dead-end road (y=1, x=3..17) + bridge down to main road
        for (int x = 3; x <= 17; x++) {
            board.addField(new Field(new HexCoordinate(x, 1), FieldType.STREET, 1));
        }
        board.addField(new Field(new HexCoordinate(3, 2), FieldType.STREET, 1));
        board.addField(new Field(new HexCoordinate(2, 3), FieldType.STREET, 1));

        // Fill remaining cells with GRASS
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 19; x++) {
                HexCoordinate coord = new HexCoordinate(x, y);
                if (board.getField(coord) == null) {
                    board.addField(new Field(coord, FieldType.GRASS));
                }
            }
        }

        return board;
    }
}
