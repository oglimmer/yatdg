package de.oglimmer.yatdg.domain;

import java.util.UUID;

public class Game {
    private final String id;
    private final Player[] players = new Player[2];
    private final Board board;
    private int turnNo;
    private GamePhase phase;
    private String winnerPlayerId; // null = tie or ongoing

    public Game(Board board) {
        this.id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        this.board = board;
        this.turnNo = 0;
        this.phase = GamePhase.WAITING_FOR_PLAYERS;
    }

    public String getId() { return id; }
    public Player[] getPlayers() { return players; }
    public Board getBoard() { return board; }
    public int getTurnNo() { return turnNo; }
    public void setTurnNo(int turnNo) { this.turnNo = turnNo; }
    public GamePhase getPhase() { return phase; }
    public void setPhase(GamePhase phase) { this.phase = phase; }
    public String getWinnerPlayerId() { return winnerPlayerId; }
    public void setWinnerPlayerId(String winnerPlayerId) { this.winnerPlayerId = winnerPlayerId; }

    public Player getPlayer(int index) { return players[index]; }

    public Player getPlayerById(String playerId) {
        for (Player p : players) {
            if (p != null && p.getId().equals(playerId)) return p;
        }
        return null;
    }

    public Player getOpponent(int playerIndex) {
        return players[1 - playerIndex];
    }

    public boolean bothPlayersDone() {
        return players[0] != null && players[1] != null
                && players[0].isDone() && players[1].isDone();
    }

    public void resetDone() {
        players[0].setDone(false);
        players[1].setDone(false);
        players[0].setSelectedUnitId(null);
        players[1].setSelectedUnitId(null);
    }
}
