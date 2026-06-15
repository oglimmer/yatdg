package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.GamePhase;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class GameManager {

    private final ConcurrentHashMap<String, Game> games = new ConcurrentHashMap<>();
    private final GameFactory gameFactory;
    private final ApplicationEventPublisher events;

    public GameManager(GameFactory gameFactory, ApplicationEventPublisher events) {
        this.gameFactory = gameFactory;
        this.events = events;
    }

    public Game createGame() {
        Game game = gameFactory.createGame();
        games.put(game.getId(), game);
        return game;
    }

    /** Create a game where player 1 is a computer opponent, ready to deploy immediately. */
    public Game createGameVsComputer() {
        Game game = gameFactory.createGame();
        gameFactory.addAiPlayer(game);
        games.put(game.getId(), game);
        // Let the AI take its first (turn 0) deploy phase right away.
        events.publishEvent(new DeployPhaseStartedEvent(game));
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
