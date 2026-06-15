package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.GamePhase;
import de.oglimmer.yatdg.domain.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Drives computer-controlled players. When a deploy phase starts, each AI
 * player queues the deployments chosen by {@link AiStrategy} (going through the
 * same {@link DeploymentService} a human would) and then ends its turn.
 */
@Service
public class AiPlayerService {

    private static final Logger log = LoggerFactory.getLogger(AiPlayerService.class);

    private final AiStrategy strategy;
    private final DeploymentService deploymentService;
    private final GameTurnService gameTurnService;

    public AiPlayerService(AiStrategy strategy, DeploymentService deploymentService,
                           GameTurnService gameTurnService) {
        this.strategy = strategy;
        this.deploymentService = deploymentService;
        this.gameTurnService = gameTurnService;
    }

    @EventListener
    public void onDeployPhaseStarted(DeployPhaseStartedEvent event) {
        playPendingTurns(event.game());
    }

    /** Let every AI player that still owes a turn take it. */
    public void playPendingTurns(Game game) {
        if (game == null || game.getPhase() != GamePhase.DEPLOYING) return;
        for (Player p : game.getPlayers()) {
            if (p != null && p.isAi() && !p.isDone()) {
                playTurn(game, p);
            }
        }
    }

    private void playTurn(Game game, Player ai) {
        for (AiStrategy.Decision d : strategy.decideDeployments(game, ai)) {
            // Two-click deploy: select the unit, then click the target field.
            deploymentService.handleSelect(game, ai, d.unitId());
            deploymentService.handleSelect(game, ai,
                    "field_" + d.field().x() + "_" + d.field().y());
        }
        log.info("AI player {} ended turn {} for game {}", ai.getIndex(), game.getTurnNo(), game.getId());
        gameTurnService.endTurn(game, ai);
    }
}
