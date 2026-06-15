package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WinConditionTest {

    // checkGameEnd only touches the game/board, so the collaborators can be null.
    private final TurnProcessor processor = new TurnProcessor(null, null, null, null);
    private final GameFactory factory = new GameFactory();

    private Game newGame(int turnNo) {
        Game game = factory.createGame();
        factory.addAiPlayer(game);
        game.setTurnNo(turnNo);
        return game;
    }

    private HexCoordinate castle(Game game) {
        return game.getBoard().getCastle().getCoordinate();
    }

    private void putOnCastle(Game game, int playerIndex) {
        Player p = game.getPlayer(playerIndex);
        Unit u = new Unit(UnitType.SWORDMAN, playerIndex);
        u.setArea(Area.BOARD);
        u.setPosition(castle(game));
        p.getUnits().add(u);
    }

    @Test
    void gamePlaysExactlyTenRounds_noEarlyOrExtraRound() {
        // Round 9 (turnNo 8) is not the last; round 10 (turnNo 9) is.
        assertFalse(processor.checkGameEnd(newGame(8)), "round 9 must not end the game");
        assertTrue(processor.checkGameEnd(newGame(9)), "round 10 must end the game (no Round 11)");
    }

    @Test
    void soleCastleHolderWinsOnFinalRound() {
        Game game = newGame(9);
        putOnCastle(game, 1);

        assertTrue(processor.checkGameEnd(game));
        assertEquals(game.getPlayer(1).getId(), game.getWinnerPlayerId());
    }

    @Test
    void contestedCastleIsATie() {
        Game game = newGame(9);
        putOnCastle(game, 0);
        putOnCastle(game, 1);

        assertTrue(processor.checkGameEnd(game));
        assertNull(game.getWinnerPlayerId(), "a castle held by both players is a tie, not a player-1 win");
    }

    @Test
    void emptyCastleIsATie() {
        Game game = newGame(9);
        assertTrue(processor.checkGameEnd(game));
        assertNull(game.getWinnerPlayerId());
    }
}
