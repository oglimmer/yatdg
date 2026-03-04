package de.oglimmer.yatdg.websocket;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.GamePhase;
import de.oglimmer.yatdg.domain.Player;
import de.oglimmer.yatdg.dto.EndTurnCommand;
import de.oglimmer.yatdg.dto.SelectCommand;
import de.oglimmer.yatdg.service.DeploymentService;
import de.oglimmer.yatdg.service.GameManager;
import de.oglimmer.yatdg.service.TurnProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.stereotype.Controller;

@Controller
public class GameWebSocketController {

    private static final Logger log = LoggerFactory.getLogger(GameWebSocketController.class);

    private final GameManager gameManager;
    private final GameEventPublisher publisher;
    private final DeploymentService deploymentService;
    private final TurnProcessor turnProcessor;

    public GameWebSocketController(GameManager gameManager, GameEventPublisher publisher,
                                   DeploymentService deploymentService, TurnProcessor turnProcessor) {
        this.gameManager = gameManager;
        this.publisher = publisher;
        this.deploymentService = deploymentService;
        this.turnProcessor = turnProcessor;
    }

    @MessageMapping("/game/{gameId}/connect")
    public void connect(@DestinationVariable String gameId, SelectCommand cmd) {
        Game game = gameManager.getGame(gameId);
        if (game == null) return;

        Player player = game.getPlayerById(cmd.playerId());
        if (player != null) {
            player.setConnected(true);
        }

        // Broadcast to all players so player 0 learns when player 1 joins
        publisher.sendStateToAllPlayers(game);
    }

    @MessageMapping("/game/{gameId}/select")
    public void select(@DestinationVariable String gameId, SelectCommand cmd) {
        Game game = gameManager.getGame(gameId);
        if (game == null || game.getPhase() != GamePhase.DEPLOYING) return;
        Player player = game.getPlayerById(cmd.playerId());
        if (player == null || player.isDone()) return;

        log.info("Select: game={}, player={}, element={}", gameId, cmd.playerId(), cmd.uiElementId());
        deploymentService.handleSelect(game, player, cmd.uiElementId());
        publisher.sendStateToPlayer(game, player);
    }

    @MessageMapping("/game/{gameId}/endturn")
    public void endTurn(@DestinationVariable String gameId, EndTurnCommand cmd) {
        Game game = gameManager.getGame(gameId);
        if (game == null || game.getPhase() != GamePhase.DEPLOYING) return;
        Player player = game.getPlayerById(cmd.playerId());
        if (player == null || player.isDone()) return;

        log.info("EndTurn: game={}, player={}", gameId, cmd.playerId());
        player.setDone(true);
        publisher.sendStateToAllPlayers(game);

        if (game.bothPlayersDone()) {
            game.setPhase(GamePhase.PROCESSING);
            publisher.sendStateToAllPlayers(game);
            turnProcessor.processTurn(game);
        }
    }
}
