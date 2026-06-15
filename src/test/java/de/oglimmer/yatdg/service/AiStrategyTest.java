package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AiStrategyTest {

    private final AiStrategy strategy = new AiStrategy();
    private final DeploymentService deploymentService = new DeploymentService();
    private final GameFactory factory = new GameFactory();

    private Game newGame(int turnNo) {
        Game game = factory.createGame();   // player 0 (unused human side)
        factory.addAiPlayer(game);          // player 1 = AI
        game.setTurnNo(turnNo);
        return game;
    }

    private Player ai(Game game) {
        return game.getPlayer(1);
    }

    private HexCoordinate castle(Game game) {
        return game.getBoard().getCastle().getCoordinate();
    }

    private UnitType typeOf(Game game, Player p, AiStrategy.Decision d) {
        return p.getUnitById(d.unitId()).getType();
    }

    private DeployType fieldType(Game game, AiStrategy.Decision d) {
        return game.getBoard().getField(d.field()).getDeployType();
    }

    /** Place a fresh board unit for the AI at a position with given hp. */
    private void placeBoardUnit(Player p, UnitType type, HexCoordinate pos, int hp) {
        Unit u = new Unit(type, p.getIndex());
        u.setArea(Area.BOARD);
        u.setPosition(pos);
        u.setHp(hp);
        p.getUnits().add(u);
    }

    @Test
    void turn0_deploysRangedToDeadEndOnly() {
        Game game = newGame(0);
        List<AiStrategy.Decision> decisions = strategy.decideDeployments(game, ai(game));

        // MAINROAD is locked on turn 0, so only the dead-end deploy happens.
        assertEquals(1, decisions.size());
        assertEquals(DeployType.DEADENDROAD, fieldType(game, decisions.get(0)));
        assertEquals(UnitType.WIZARD, typeOf(game, ai(game), decisions.get(0)));
    }

    @Test
    void turn1_noAnchor_seizesCastleWithSwordman() {
        Game game = newGame(1);
        Player p = ai(game);

        List<AiStrategy.Decision> decisions = strategy.decideDeployments(game, p);
        assertEquals(2, decisions.size());

        AiStrategy.Decision main = byField(game, decisions, DeployType.MAINROAD);
        AiStrategy.Decision dead = byField(game, decisions, DeployType.DEADENDROAD);
        assertEquals(UnitType.SWORDMAN, typeOf(game, p, main));
        assertEquals(UnitType.WIZARD, typeOf(game, p, dead));
    }

    @Test
    void healthyAnchor_reinforcesLaneWithArcherInsteadOfSwordman() {
        Game game = newGame(2);
        Player p = ai(game);
        placeBoardUnit(p, UnitType.SWORDMAN, castle(game), 40); // healthy holder

        AiStrategy.Decision main = byField(game, strategy.decideDeployments(game, p), DeployType.MAINROAD);
        assertEquals(UnitType.ARCHER, typeOf(game, p, main),
                "with a healthy anchor the bot reinforces the lane with ranged fire");
    }

    @Test
    void woundedAnchor_isRelievedWithFreshSwordman() {
        Game game = newGame(2);
        Player p = ai(game);
        placeBoardUnit(p, UnitType.SWORDMAN, castle(game), 5); // about to die

        AiStrategy.Decision main = byField(game, strategy.decideDeployments(game, p), DeployType.MAINROAD);
        assertEquals(UnitType.SWORDMAN, typeOf(game, p, main),
                "a wounded holder is relieved by the reserve Swordman");
    }

    @Test
    void decisionsAreAcceptedByTheRealDeploymentValidation() {
        Game game = newGame(1);
        Player p = ai(game);

        List<AiStrategy.Decision> decisions = strategy.decideDeployments(game, p);
        for (AiStrategy.Decision d : decisions) {
            deploymentService.handleSelect(game, p, d.unitId());
            deploymentService.handleSelect(game, p, "field_" + d.field().x() + "_" + d.field().y());
            assertEquals(d.field(), p.getUnitById(d.unitId()).getNextPoint(),
                    "every chosen deployment must pass the engine's validation");
        }
        // Two distinct units queued onto two distinct fields.
        long queued = p.getUnits().stream().filter(u -> u.getNextPoint() != null).count();
        assertEquals(2, queued);
    }

    @Test
    void neverQueuesTheSameUnitTwice() {
        Game game = newGame(1);
        Player p = ai(game);
        List<AiStrategy.Decision> decisions = strategy.decideDeployments(game, p);
        long distinctUnits = decisions.stream().map(AiStrategy.Decision::unitId).distinct().count();
        assertEquals(decisions.size(), distinctUnits);
    }

    private AiStrategy.Decision byField(Game game, List<AiStrategy.Decision> decisions, DeployType type) {
        return decisions.stream()
                .filter(d -> fieldType(game, d) == type)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no deployment to " + type));
    }
}
