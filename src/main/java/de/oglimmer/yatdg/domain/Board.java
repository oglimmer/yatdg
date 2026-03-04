package de.oglimmer.yatdg.domain;

import java.util.*;

public class Board {
    private final Map<HexCoordinate, Field> fields = new LinkedHashMap<>();

    public void addField(Field field) {
        fields.put(field.getCoordinate(), field);
    }

    public Field getField(HexCoordinate coord) {
        return fields.get(coord);
    }

    public Collection<Field> getAllFields() {
        return fields.values();
    }

    public List<Field> getNeighbors(HexCoordinate coord) {
        List<Field> result = new ArrayList<>();
        for (HexCoordinate nc : coord.neighbors()) {
            Field f = fields.get(nc);
            if (f != null) {
                result.add(f);
            }
        }
        return result;
    }

    public List<Field> getDeployFields(int playerIndex) {
        return fields.values().stream()
                .filter(f -> f.getType() == FieldType.DEPLOY && f.getOwnerIndex() == playerIndex)
                .toList();
    }

    public Field getCastle() {
        return fields.values().stream()
                .filter(f -> f.getType() == FieldType.CASTLE)
                .findFirst()
                .orElseThrow();
    }

    /**
     * All fields within hex distance of coord.
     */
    public List<Field> fieldsWithinRange(HexCoordinate coord, int range) {
        List<Field> result = new ArrayList<>();
        for (Field f : fields.values()) {
            if (!f.getCoordinate().equals(coord) && coord.distanceTo(f.getCoordinate()) <= range) {
                result.add(f);
            }
        }
        return result;
    }
}
