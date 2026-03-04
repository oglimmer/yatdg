package de.oglimmer.yatdg.websocket;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.domain.Player;
import de.oglimmer.yatdg.service.GameManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;

import java.util.concurrent.ConcurrentHashMap;

@Component
public class WebSocketEventListener {

    private static final Logger log = LoggerFactory.getLogger(WebSocketEventListener.class);

    private record PlayerSession(String gameId, String playerId) {}

    private final ConcurrentHashMap<String, PlayerSession> sessionMap = new ConcurrentHashMap<>();
    private final GameManager gameManager;
    private final GameEventPublisher publisher;

    public WebSocketEventListener(GameManager gameManager, GameEventPublisher publisher) {
        this.gameManager = gameManager;
        this.publisher = publisher;
    }

    @EventListener
    public void handleSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        String destination = accessor.getDestination();
        if (destination == null || sessionId == null) return;

        // Parse /topic/game/{gameId}/player/{playerId}
        String prefix = "/topic/game/";
        if (!destination.startsWith(prefix)) return;

        String rest = destination.substring(prefix.length());
        int playerIdx = rest.indexOf("/player/");
        if (playerIdx < 0) return;

        String gameId = rest.substring(0, playerIdx);
        String playerId = rest.substring(playerIdx + "/player/".length());

        sessionMap.put(sessionId, new PlayerSession(gameId, playerId));

        Game game = gameManager.getGame(gameId);
        if (game == null) return;

        Player player = game.getPlayerById(playerId);
        if (player == null) return;

        player.setConnected(true);
        log.info("Player connected: game={}, player={}, session={}", gameId, playerId, sessionId);

        publisher.sendOpponentStatus(game, player, true);
    }

    @EventListener
    public void handleDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        if (sessionId == null) return;

        PlayerSession ps = sessionMap.remove(sessionId);
        if (ps == null) return;

        Game game = gameManager.getGame(ps.gameId());
        if (game == null) return;

        Player player = game.getPlayerById(ps.playerId());
        if (player == null) return;

        player.setConnected(false);
        log.info("Player disconnected: game={}, player={}, session={}", ps.gameId(), ps.playerId(), sessionId);

        publisher.sendOpponentStatus(game, player, false);
    }
}
