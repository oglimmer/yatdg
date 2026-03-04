package de.oglimmer.yatdg.domain;

public class Field {
    private final HexCoordinate coordinate;
    private final FieldType type;
    private final int ownerIndex;     // 0 or 1 for STREET/DEPLOY, -1 for GRASS/CASTLE
    private final DeployType deployType; // non-null only for DEPLOY fields

    public Field(HexCoordinate coordinate, FieldType type, int ownerIndex, DeployType deployType) {
        this.coordinate = coordinate;
        this.type = type;
        this.ownerIndex = ownerIndex;
        this.deployType = deployType;
    }

    public Field(HexCoordinate coordinate, FieldType type, int ownerIndex) {
        this(coordinate, type, ownerIndex, null);
    }

    public Field(HexCoordinate coordinate, FieldType type) {
        this(coordinate, type, -1, null);
    }

    public HexCoordinate getCoordinate() { return coordinate; }
    public FieldType getType() { return type; }
    public int getOwnerIndex() { return ownerIndex; }
    public DeployType getDeployType() { return deployType; }

    public boolean isTraversableBy(int playerIndex) {
        return switch (type) {
            case STREET -> ownerIndex == playerIndex || ownerIndex == -1;
            case CASTLE -> true;
            case DEPLOY -> ownerIndex == playerIndex;
            default -> false;
        };
    }
}
