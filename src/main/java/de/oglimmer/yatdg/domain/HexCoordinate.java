package de.oglimmer.yatdg.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Flat-top hex grid with odd-row offset coordinates.
 */
public record HexCoordinate(int x, int y) {

    /**
     * Returns the (up to 6) neighbors of this hex using odd-row offset rules.
     */
    public List<HexCoordinate> neighbors() {
        List<HexCoordinate> result = new ArrayList<>(6);
        boolean oddRow = (y % 2) != 0;

        if (oddRow) {
            result.add(new HexCoordinate(x + 1, y - 1));
            result.add(new HexCoordinate(x,     y - 1));
            result.add(new HexCoordinate(x - 1, y));
            result.add(new HexCoordinate(x + 1, y));
            result.add(new HexCoordinate(x + 1, y + 1));
            result.add(new HexCoordinate(x,     y + 1));
        } else {
            result.add(new HexCoordinate(x,     y - 1));
            result.add(new HexCoordinate(x - 1, y - 1));
            result.add(new HexCoordinate(x - 1, y));
            result.add(new HexCoordinate(x + 1, y));
            result.add(new HexCoordinate(x,     y + 1));
            result.add(new HexCoordinate(x - 1, y + 1));
        }
        return result;
    }

    /**
     * Offset-coordinate hex distance (convert to cube first).
     */
    public int distanceTo(HexCoordinate other) {
        // Convert odd-row offset to cube coordinates
        int[] a = toCube();
        int[] b = other.toCube();
        return (Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]) + Math.abs(a[2] - b[2])) / 2;
    }

    private int[] toCube() {
        int col = x;
        int row = y;
        int cubeX = col - (row - (row & 1)) / 2;
        int cubeZ = row;
        int cubeY = -cubeX - cubeZ;
        return new int[]{cubeX, cubeY, cubeZ};
    }

    @Override
    public String toString() {
        return "(" + x + "," + y + ")";
    }
}
