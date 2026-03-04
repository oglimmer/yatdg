package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.GamePhase;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class GameManager {

    private final ConcurrentHashMap<String, Game> games = new ConcurrentHashMap<>();
    private final GameFactory gameFactory;

    public GameManager(GameFactory gameFactory) {
        this.gameFactory = gameFactory;
    }

    public Game createGame() {
        Game game = gameFactory.createGame();
        games.put(game.getId(), game);
        return game;
    }

    public Game joinGame(String gameId) {
        Game game = games.get(gameId);
        if (game == null) throw new IllegalArgumentException("Game not found: " + gameId);
        if (game.getPhase() != GamePhase.WAITING_FOR_PLAYERS) {
            throw new IllegalStateException("Game already full");
        }
        gameFactory.addSecondPlayer(game);
        return game;
    }

    public Game getGame(String gameId) {
        return games.get(gameId);
    }

    public Collection<Game> listWaitingGames() {
        return games.values().stream()
                .filter(g -> g.getPhase() == GamePhase.WAITING_FOR_PLAYERS)
                .toList();
    }

    public Collection<Game> listAllGames() {
        return games.values();
    }

    public boolean removeGame(String gameId) {
        return games.remove(gameId) != null;
    }
}
