package de.oglimmer.yatdg.dto;

public record BattleEventDto(String attackerId, String targetId, int damage, String type) {}
