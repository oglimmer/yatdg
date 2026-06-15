package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.GamePhase;
import de.oglimmer.yatdg.domain.Player;
import de.oglimmer.yatdg.websocket.GameEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Central place to end a player's turn and kick off turn processing once both
 * players are done. Shared by the human WebSocket controller and the AI player
 * service so the "both done -> process once" guard lives in a single spot.
 */
@Service
public class GameTurnService {

    private final GameEventPublisher publisher;
    private final TurnProcessor turnProcessor;

    public GameTurnService(GameEventPublisher publisher, TurnProcessor turnProcessor) {
        this.publisher = publisher;
        this.turnProcessor = turnProcessor;
    }

    public void endTurn(Game game, Player player) {
        if (game == null || game.getPhase() != GamePhase.DEPLOYING) return;
        if (player == null || player.isDone()) return;

        player.setDone(true);
        publisher.sendStateToAllPlayers(game);

        // Guard against two callers (e.g. human end-turn racing the AI) both
        // launching the async turn processor.
        synchronized (game) {
            if (game.getPhase() == GamePhase.DEPLOYING && game.bothPlayersDone()) {
                game.setPhase(GamePhase.PROCESSING);
                publisher.sendStateToAllPlayers(game);
                turnProcessor.processTurn(game);
            }
        }
    }
}
