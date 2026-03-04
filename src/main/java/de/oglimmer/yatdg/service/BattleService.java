package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import de.oglimmer.yatdg.dto.BattleEventDto;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class BattleService {

    /**
     * Execute ranged battles. Returns battle events for animation.
     */
    public List<BattleEventDto> resolveRangedBattles(Game game) {
        List<BattleEventDto> events = new ArrayList<>();

        for (Player p : game.getPlayers()) {
            Player opponent = game.getOpponent(p.getIndex());
            for (Unit u : p.getBoardUnits()) {
                if (!u.getType().isRanged() || u.isDead()) continue;

                List<Unit> targets = findRangedTargets(game, u, opponent);
                if (targets.isEmpty()) continue;

                Unit target = targets.get(ThreadLocalRandom.current().nextInt(targets.size()));
                int damage = (int) Math.floor(u.getType().getRangedAttack() * ThreadLocalRandom.current().nextDouble());
                if (damage > 0) {
                    target.applyDamage(damage);
                    events.add(new BattleEventDto(u.getId(), target.getId(), damage, "RANGED"));
                }
            }
        }
        return events;
    }

    /**
     * Execute melee battles. Returns battle events for animation.
     */
    public List<BattleEventDto> resolveMeleeBattles(Game game) {
        List<BattleEventDto> events = new ArrayList<>();
        List<Unit> p0Units = game.getPlayer(0).getBoardUnits();
        List<Unit> p1Units = game.getPlayer(1).getBoardUnits();

        for (Unit u0 : p0Units) {
            if (u0.isDead()) continue;
            for (Unit u1 : p1Units) {
                if (u1.isDead()) continue;
                if (u0.getPosition().equals(u1.getPosition())) {
                    // Simultaneous melee
                    int dmg0 = meleeRoll(u0);
                    int dmg1 = meleeRoll(u1);
                    if (dmg0 > 0) {
                        u1.applyDamage(dmg0);
                        events.add(new BattleEventDto(u0.getId(), u1.getId(), dmg0, "MELEE"));
                    }
                    if (dmg1 > 0) {
                        u0.applyDamage(dmg1);
                        events.add(new BattleEventDto(u1.getId(), u0.getId(), dmg1, "MELEE"));
                    }
                }
            }
        }
        return events;
    }

    /**
     * Remove dead units to graveyard.
     */
    public void removeDeadUnits(Game game) {
        for (Player p : game.getPlayers()) {
            Player opponent = game.getOpponent(p.getIndex());
            for (Unit u : p.getUnits()) {
                if (u.getArea() == Area.BOARD && u.isDead()) {
                    u.setArea(Area.GRAVEYARD);
                    u.setPosition(null);
                    opponent.addScore(u.getType().getMaxHp());
                }
            }
        }
    }

    private List<Unit> findRangedTargets(Game game, Unit attacker, Player opponent) {
        List<Unit> targets = new ArrayList<>();
        int range = attacker.getType().getRange();

        for (Unit enemy : opponent.getBoardUnits()) {
            if (enemy.isDead()) continue;
            if (range == Integer.MAX_VALUE) {
                // Wizard: any enemy on board
                targets.add(enemy);
            } else {
                int dist = attacker.getPosition().distanceTo(enemy.getPosition());
                if (dist <= range) {
                    targets.add(enemy);
                }
            }
        }
        return targets;
    }

    private int meleeRoll(Unit u) {
        int atk = u.getType().getMeleeAttack();
        if (atk <= 0) return 0;
        return (int) Math.floor(atk * ThreadLocalRandom.current().nextDouble());
    }
}
