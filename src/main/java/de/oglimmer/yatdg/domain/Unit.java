package de.oglimmer.yatdg.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class Unit {
    private final String id;
    private final UnitType type;
    private final int ownerIndex;
    private int hp;
    private HexCoordinate position;
    private Area area;
    private HexCoordinate nextPoint;          // set during deployment, consumed by TurnProcessor
    private final List<HexCoordinate> pointHistory = new ArrayList<>();

    public Unit(UnitType type, int ownerIndex) {
        this.id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        this.type = type;
        this.ownerIndex = ownerIndex;
        this.hp = type.getMaxHp();
        this.area = Area.HAND;
    }

    public String getId() { return id; }
    public UnitType getType() { return type; }
    public int getOwnerIndex() { return ownerIndex; }
    public int getHp() { return hp; }
    public void setHp(int hp) { this.hp = hp; }
    public HexCoordinate getPosition() { return position; }
    public void setPosition(HexCoordinate position) { this.position = position; }
    public Area getArea() { return area; }
    public void setArea(Area area) { this.area = area; }
    public HexCoordinate getNextPoint() { return nextPoint; }
    public void setNextPoint(HexCoordinate nextPoint) { this.nextPoint = nextPoint; }
    public List<HexCoordinate> getPointHistory() { return pointHistory; }

    public void applyDamage(int damage) {
        this.hp = Math.max(0, this.hp - damage);
    }

    public boolean isDead() {
        return hp <= 0;
    }

    public void moveTo(HexCoordinate coord) {
        if (this.position != null) {
            pointHistory.add(this.position);
        }
        this.position = coord;
    }
}
