package de.oglimmer.yatdg.dto;

public record UnitDto(String id, int x, int y, String name, int hp, int maxHp,
                      String color, boolean selectable, String area,
                      int meleeAtk, int rangedAtk, int range, String deployRestriction) {}
