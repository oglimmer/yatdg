package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import de.oglimmer.yatdg.dto.BattleEventDto;
import de.oglimmer.yatdg.websocket.GameEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class TurnProcessor {

    private static final Logger log = LoggerFactory.getLogger(TurnProcessor.class);
    private static final int MAX_TURNS = 10;
    private static final long STEP_DELAY_MS = 180;
    private static final int CASTLE_BONUS = 100;
    private static final int CASTLE_TURN_BONUS = 20;

    private final MovementService movementService;
    private final BattleService battleService;
    private final GameEventPublisher publisher;
    private final ApplicationEventPublisher events;

    public TurnProcessor(MovementService movementService, BattleService battleService,
                         GameEventPublisher publisher, ApplicationEventPublisher events) {
        this.movementService = movementService;
        this.battleService = battleService;
        this.publisher = publisher;
        this.events = events;
    }

    @Async
    public void processTurn(Game game) {
        try {
            log.info("Processing turn {} for game {}", game.getTurnNo(), game.getId());

            // 1. Place deployed units
            movementService.placeDeployedUnits(game);
            publisher.sendStateToAllPlayers(game);
            sleep();

            // 2. Movement/battle loop
            boolean changed = true;
            while (changed) {
                changed = false;

                // Movement phase
                boolean moved = movementService.moveAllUnits(game);
                if (moved) {
                    changed = true;
                    publisher.sendStateToAllPlayers(game);
                    sleep();
                }

                // Ranged battle phase
                List<BattleEventDto> rangedEvents = battleService.resolveRangedBattles(game);
                if (!rangedEvents.isEmpty()) {
                    changed = true;
                    publisher.sendBattleEvents(game, rangedEvents);
                    sleep();
                    battleService.removeDeadUnits(game);
                    publisher.sendStateToAllPlayers(game);
                    sleep();
                }

                // Melee battle phase
                List<BattleEventDto> meleeEvents = battleService.resolveMeleeBattles(game);
                if (!meleeEvents.isEmpty()) {
                    changed = true;
                    publisher.sendBattleEvents(game, meleeEvents);
                    sleep();
                    battleService.removeDeadUnits(game);
                    publisher.sendStateToAllPlayers(game);
                    sleep();
                }
            }

            // 3. Award castle turn bonus if exactly one player occupies it
            awardCastleTurnBonus(game);

            // 4. Check win conditions or advance turn
            if (checkGameEnd(game)) {
                game.setPhase(GamePhase.FINISHED);
                publisher.sendStateToAllPlayers(game);
            } else {
                // Grant each player 1 random unit of the same type
                grantRandomUnit(game);

                game.setTurnNo(game.getTurnNo() + 1);
                game.resetDone();
                game.setPhase(GamePhase.DEPLOYING);
                publisher.sendStateToAllPlayers(game);

                // Let computer-controlled players take the new deploy phase.
                events.publishEvent(new DeployPhaseStartedEvent(game));
            }

        } catch (Exception e) {
            log.error("Error processing turn for game " + game.getId(), e);
        }
    }

    private void awardCastleTurnBonus(Game game) {
        Player sole = soleCastleHolder(game);
        if (sole != null) {
            sole.addScore(CASTLE_TURN_BONUS);
            log.info("Castle turn bonus +{} to player {} in game {}", CASTLE_TURN_BONUS, sole.getIndex(), game.getId());
        }
    }

    // package-private for testing
    boolean checkGameEnd(Game game) {
        // turnNo is 0-based and incremented only after a successful turn, so the
        // game must end while processing the last turn (turnNo == MAX_TURNS - 1),
        // otherwise an extra "Round MAX_TURNS+1" would be played.
        boolean lastTurn = game.getTurnNo() >= MAX_TURNS - 1;
        boolean noUnitsLeft = hasNoUnitsLeft(game);

        if (lastTurn || noUnitsLeft) {
            Player winner = soleCastleHolder(game);
            if (winner != null) {
                winner.addScore(CASTLE_BONUS);
                game.setWinnerPlayerId(winner.getId());
            }
            // A contested or empty castle leaves winnerPlayerId null -> tie.
            return true;
        }

        return false;
    }

    /**
     * Returns the player that solely occupies the castle, or null if the castle
     * is empty or contested by both players (a contested castle is a tie).
     */
    private Player soleCastleHolder(Game game) {
        HexCoordinate castle = game.getBoard().getCastle().getCoordinate();
        Player holder = null;
        for (Player p : game.getPlayers()) {
            for (Unit u : p.getBoardUnits()) {
                if (u.getPosition().equals(castle)) {
                    if (holder == null) {
                        holder = p;
                    } else if (holder != p) {
                        return null; // both players on the castle -> tie
                    }
                }
            }
        }
        return holder;
    }

    private void grantRandomUnit(Game game) {
        Player p0 = game.getPlayer(0);
        Player p1 = game.getPlayer(1);
        int board0 = p0.getBoardUnits().size();
        int board1 = p1.getBoardUnits().size();

        if (board0 == 0 && board1 == 0) {
            // No units on board — both players get a unit
            grantUnit(p0);
            grantUnit(p1);
        } else if (board0 < board1) {
            grantUnit(p0);
        } else if (board1 < board0) {
            grantUnit(p1);
        }
        // Equal board units (and not both zero) — nobody gets a unit
    }

    private void grantUnit(Player p) {
        UnitType[] types = UnitType.values();
        UnitType type = types[ThreadLocalRandom.current().nextInt(types.length)];
        p.getUnits().add(new Unit(type, p.getIndex()));
        log.info("Granted {} to player {}", type, p.getIndex());
    }

    private boolean hasNoUnitsLeft(Game game) {
        for (Player p : game.getPlayers()) {
            boolean hasHand = p.getUnits().stream().anyMatch(u -> u.getArea() == Area.HAND);
            boolean hasBoard = !p.getBoardUnits().isEmpty();
            if (hasHand || hasBoard) return false;
        }
        return true;
    }

    private void sleep() {
        try {
            Thread.sleep(STEP_DELAY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
