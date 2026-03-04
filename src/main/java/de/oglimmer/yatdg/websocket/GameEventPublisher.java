package de.oglimmer.yatdg.websocket;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.Player;
import de.oglimmer.yatdg.dto.BattleEventDto;
import de.oglimmer.yatdg.dto.GameStateDto;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class GameEventPublisher {

    private final SimpMessagingTemplate messaging;

    public GameEventPublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public void sendStateToAllPlayers(Game game) {
        for (Player p : game.getPlayers()) {
            if (p != null) {
                sendStateToPlayer(game, p);
            }
        }
    }

    public void sendStateToPlayer(Game game, Player player) {
        GameStateDto dto = GameStateDto.from(game, player);
        messaging.convertAndSend(
                "/topic/game/" + game.getId() + "/player/" + player.getId(),
                Map.of("type", "STATE", "data", dto));
    }

    public void sendBattleEvents(Game game, List<BattleEventDto> events) {
        for (Player p : game.getPlayers()) {
            if (p != null) {
                messaging.convertAndSend(
                        "/topic/game/" + game.getId() + "/player/" + p.getId(),
                        Map.of("type", "BATTLE", "data", events));
            }
        }
    }

    public void sendHelpText(Game game, String text) {
        for (Player p : game.getPlayers()) {
            if (p != null) {
                messaging.convertAndSend(
                        "/topic/game/" + game.getId() + "/player/" + p.getId(),
                        Map.of("type", "HELP", "data", text));
            }
        }
    }

    public void sendOpponentStatus(Game game, Player changedPlayer, boolean connected) {
        Player opponent = game.getOpponent(changedPlayer.getIndex());
        if (opponent != null) {
            messaging.convertAndSend(
                    "/topic/game/" + game.getId() + "/player/" + opponent.getId(),
                    Map.of("type", "OPPONENT_STATUS", "data", Map.of("connected", connected)));
        }
    }
}
