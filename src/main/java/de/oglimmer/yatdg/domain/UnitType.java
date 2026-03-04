package de.oglimmer.yatdg.domain;

public enum UnitType {
    SWORDMAN(40, 10, 0, 0, true),
    ARCHER(20, 3, 15, 2, false),
    WIZARD(15, 0, 6, Integer.MAX_VALUE, false),
    RAM(5, 0, 25, 1, false);

    private final int maxHp;
    private final int meleeAttack;
    private final int rangedAttack;
    private final int range;
    private final boolean mainroadOnly;

    UnitType(int maxHp, int meleeAttack, int rangedAttack, int range, boolean mainroadOnly) {
        this.maxHp = maxHp;
        this.meleeAttack = meleeAttack;
        this.rangedAttack = rangedAttack;
        this.range = range;
        this.mainroadOnly = mainroadOnly;
    }

    public int getMaxHp() { return maxHp; }
    public int getMeleeAttack() { return meleeAttack; }
    public int getRangedAttack() { return rangedAttack; }
    public int getRange() { return range; }
    public boolean isMainroadOnly() { return mainroadOnly; }
    public boolean isRanged() { return rangedAttack > 0; }
}
