package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.Game;

/**
 * Published whenever a game enters (or re-enters) the DEPLOYING phase, so that
 * computer-controlled players can take their turn. Decoupled via Spring events
 * to avoid a construction cycle between {@link TurnProcessor} and the AI services.
 */
public record DeployPhaseStartedEvent(Game game) {
}
