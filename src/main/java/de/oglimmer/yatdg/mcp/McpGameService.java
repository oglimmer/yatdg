package de.oglimmer.yatdg.mcp;

import de.oglimmer.yatdg.domain.*;
import de.oglimmer.yatdg.service.DeploymentService;
import de.oglimmer.yatdg.service.GameManager;
import de.oglimmer.yatdg.service.TurnProcessor;
import de.oglimmer.yatdg.websocket.GameEventPublisher;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * High-level game operations exposed to the MCP layer. Wraps the existing game services
 * and produces plain {@link Map}/{@link List} structures that serialize cleanly to JSON
 * for an LLM client, including the legal-move information needed to actually play.
 */
@Service
public class McpGameService {

    private static final int MAX_TURNS = 10;

    private final GameManager gameManager;
    private final DeploymentService deploymentService;
    private final TurnProcessor turnProcessor;
    private final GameEventPublisher publisher;

    public McpGameService(GameManager gameManager, DeploymentService deploymentService,
                          TurnProcessor turnProcessor, GameEventPublisher publisher) {
        this.gameManager = gameManager;
        this.deploymentService = deploymentService;
        this.turnProcessor = turnProcessor;
        this.publisher = publisher;
    }

    // --- Operations ----------------------------------------------------------

    public Map<String, Object> createGame() {
        Game game = gameManager.createGame();
        Player you = game.getPlayer(0);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "Game created. You are player 0. Waiting for a second player to join.");
        result.put("gameId", game.getId());
        result.put("yourPlayerId", you.getId());
        result.put("yourPlayerIndex", 0);
        result.put("note", "Share gameId so an opponent can join_game, or call join_game yourself "
                + "to control player 1 and play both sides.");
        result.put("state", state(game, you));
        return result;
    }

    public Map<String, Object> joinGame(String gameId) {
        requireGame(gameId); // nicer error message than the manager's if missing
        Game game = gameManager.joinGame(gameId); // throws if full / not found
        Player you = game.getPlayer(1);
        publisher.sendStateToAllPlayers(game);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "Joined game as player 1. The deploying phase has begun.");
        result.put("gameId", game.getId());
        result.put("yourPlayerId", you.getId());
        result.put("yourPlayerIndex", 1);
        result.put("state", state(game, you));
        return result;
    }

    public Map<String, Object> listWaitingGames() {
        List<Map<String, Object>> games = new ArrayList<>();
        for (Game g : gameManager.listWaitingGames()) {
            games.add(Map.of("gameId", g.getId(), "phase", g.getPhase().name()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("waitingGames", games);
        result.put("count", games.size());
        return result;
    }

    public Map<String, Object> getState(String gameId, String playerId) {
        Game game = requireGame(gameId);
        Player viewer = playerId == null ? null : game.getPlayerById(playerId);
        if (playerId != null && viewer == null) {
            throw new IllegalArgumentException("No player with id '" + playerId + "' in game " + gameId);
        }
        return state(game, viewer);
    }

    public Map<String, Object> deployUnit(String gameId, String playerId, String unitId, int x, int y) {
        Game game = requireGame(gameId);
        Player player = requirePlayer(game, playerId);
        if (game.getPhase() != GamePhase.DEPLOYING) {
            throw new IllegalArgumentException("Cannot deploy now: game phase is " + game.getPhase()
                    + " (deployment is only allowed during DEPLOYING)");
        }
        if (player.isDone()) {
            throw new IllegalArgumentException("You have already ended your turn; you cannot deploy more units");
        }

        deploymentService.deployUnit(game, player, unitId, new HexCoordinate(x, y));
        publisher.sendStateToPlayer(game, player);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "Unit '" + unitId + "' queued to deploy at (" + x + "," + y
                + "). It is placed on the board when the turn is processed. Call end_turn when finished deploying.");
        result.put("state", state(game, player));
        return result;
    }

    public Map<String, Object> clearDeployment(String gameId, String playerId, String unitId) {
        Game game = requireGame(gameId);
        Player player = requirePlayer(game, playerId);
        if (game.getPhase() != GamePhase.DEPLOYING) {
            throw new IllegalArgumentException("Cannot change deployment now: game phase is " + game.getPhase());
        }
        deploymentService.clearDeployment(player, unitId);
        publisher.sendStateToPlayer(game, player);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "Cleared the queued deployment for unit '" + unitId + "'.");
        result.put("state", state(game, player));
        return result;
    }

    public Map<String, Object> endTurn(String gameId, String playerId) {
        Game game = requireGame(gameId);
        Player player = requirePlayer(game, playerId);
        if (game.getPhase() != GamePhase.DEPLOYING) {
            throw new IllegalArgumentException("Cannot end turn now: game phase is " + game.getPhase());
        }
        if (player.isDone()) {
            throw new IllegalArgumentException("You have already ended your turn this round");
        }

        player.setDone(true);
        publisher.sendStateToAllPlayers(game);

        boolean processing = false;
        if (game.bothPlayersDone()) {
            game.setPhase(GamePhase.PROCESSING);
            publisher.sendStateToAllPlayers(game);
            turnProcessor.processTurn(game); // async: movement + battles resolve in the background
            processing = true;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", processing
                ? "Both players have ended their turn. The turn is being processed (movement and battles); "
                  + "poll get_state until the phase returns to DEPLOYING or becomes FINISHED."
                : "You have ended your turn. Waiting for your opponent to end theirs.");
        result.put("processing", processing);
        result.put("state", state(game, player));
        return result;
    }

    // --- State serialization -------------------------------------------------

    private Map<String, Object> state(Game game, Player viewer) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("gameId", game.getId());
        s.put("phase", game.getPhase().name());
        s.put("turnNo", game.getTurnNo());
        s.put("round", game.getTurnNo() + 1);
        s.put("maxRounds", MAX_TURNS);
        s.put("finished", game.getPhase() == GamePhase.FINISHED);
        if (game.getPhase() == GamePhase.FINISHED) {
            s.put("winnerPlayerId", game.getWinnerPlayerId());
            s.put("outcome", outcomeText(game, viewer));
        }

        HexCoordinate castle = game.getBoard().getCastle().getCoordinate();
        s.put("castle", coord(castle));

        // Players overview (ids are exposed — there is no real auth in this game).
        List<Map<String, Object>> players = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p == null) {
                continue;
            }
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("playerId", p.getId());
            pm.put("index", p.getIndex());
            pm.put("color", p.getIndex() == 0 ? "yellow" : "brown");
            pm.put("score", p.getScore());
            pm.put("done", p.isDone());
            pm.put("connected", p.isConnected());
            pm.put("handUnitCount", p.getHandUnits().size());
            pm.put("boardUnitCount", p.getBoardUnits().size());
            players.add(pm);
        }
        s.put("players", players);

        // All units currently on the board (visible to everyone).
        List<Map<String, Object>> boardUnits = new ArrayList<>();
        for (Player p : game.getPlayers()) {
            if (p == null) {
                continue;
            }
            for (Unit u : p.getBoardUnits()) {
                boardUnits.add(boardUnit(u, viewer));
            }
        }
        s.put("boardUnits", boardUnits);

        // Viewer-specific information needed to actually take actions.
        if (viewer != null) {
            Map<String, Object> you = new LinkedHashMap<>();
            you.put("playerId", viewer.getId());
            you.put("index", viewer.getIndex());
            you.put("score", viewer.getScore());
            you.put("done", viewer.isDone());

            List<Map<String, Object>> hand = new ArrayList<>();
            for (Unit u : viewer.getHandUnits()) {
                hand.add(handUnit(game, viewer, u));
            }
            you.put("hand", hand);
            you.put("deployFields", deployFields(game, viewer));
            you.put("canDeploy", game.getPhase() == GamePhase.DEPLOYING && !viewer.isDone());
            you.put("canEndTurn", game.getPhase() == GamePhase.DEPLOYING && !viewer.isDone());
            s.put("you", you);
        }

        s.put("help", helpText(game, viewer));
        return s;
    }

    private Map<String, Object> boardUnit(Unit u, Player viewer) {
        Map<String, Object> m = unitStats(u);
        m.put("position", coord(u.getPosition()));
        m.put("ownerIndex", u.getOwnerIndex());
        if (viewer != null) {
            m.put("owner", u.getOwnerIndex() == viewer.getIndex() ? "you" : "opponent");
        }
        return m;
    }

    private Map<String, Object> handUnit(Game game, Player viewer, Unit u) {
        Map<String, Object> m = unitStats(u);
        if (u.getNextPoint() != null) {
            m.put("queuedDeployAt", coord(u.getNextPoint()));
            m.put("validDeployTargets", List.of());
        } else {
            m.put("queuedDeployAt", null);
            m.put("validDeployTargets", validDeployTargets(game, viewer, u));
        }
        return m;
    }

    private Map<String, Object> unitStats(Unit u) {
        UnitType t = u.getType();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("type", t.name());
        m.put("hp", u.getHp());
        m.put("maxHp", t.getMaxHp());
        m.put("meleeAttack", t.getMeleeAttack());
        m.put("rangedAttack", t.getRangedAttack());
        m.put("range", t.getRange() == Integer.MAX_VALUE ? -1 : t.getRange());
        m.put("rangeNote", t.getRange() == Integer.MAX_VALUE ? "unlimited" : t.getRange() + " hex(es)");
        m.put("deployRestriction", t.isMainroadOnly() ? "MAINROAD deploy field only (from round 2)"
                                                       : "any of your deploy fields");
        return m;
    }

    private List<Map<String, Object>> validDeployTargets(Game game, Player player, Unit unit) {
        List<Map<String, Object>> targets = new ArrayList<>();
        for (Field f : game.getBoard().getDeployFields(player.getIndex())) {
            if (unit.getType().isMainroadOnly() && f.getDeployType() != DeployType.MAINROAD) {
                continue;
            }
            if (f.getDeployType() == DeployType.MAINROAD && game.getTurnNo() < 1) {
                continue;
            }
            boolean occupied = player.getUnits().stream()
                    .anyMatch(x -> x.getNextPoint() != null && x.getNextPoint().equals(f.getCoordinate()));
            if (occupied) {
                continue;
            }
            Map<String, Object> target = coord(f.getCoordinate());
            target.put("deployType", f.getDeployType().name());
            targets.add(target);
        }
        return targets;
    }

    private List<Map<String, Object>> deployFields(Game game, Player player) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Field f : game.getBoard().getDeployFields(player.getIndex())) {
            Map<String, Object> m = coord(f.getCoordinate());
            m.put("deployType", f.getDeployType().name());
            boolean availableThisTurn = !(f.getDeployType() == DeployType.MAINROAD && game.getTurnNo() < 1);
            m.put("availableThisTurn", availableThisTurn);
            boolean occupied = player.getUnits().stream()
                    .anyMatch(x -> x.getNextPoint() != null && x.getNextPoint().equals(f.getCoordinate()));
            m.put("occupiedByQueuedUnit", occupied);
            fields.add(m);
        }
        return fields;
    }

    private String helpText(Game game, Player viewer) {
        switch (game.getPhase()) {
            case WAITING_FOR_PLAYERS:
                return "Waiting for a second player. Call join_game to fill the seat.";
            case PROCESSING:
                return "The turn is being processed (movement and battles). Poll get_state until "
                        + "the phase returns to DEPLOYING or becomes FINISHED.";
            case FINISHED:
                return "The game is over. " + outcomeText(game, viewer);
            case DEPLOYING:
            default:
                if (viewer != null && viewer.isDone()) {
                    return "You have ended your turn. Waiting for your opponent.";
                }
                return "Deploy units from your hand onto valid deploy fields, then call end_turn. "
                        + "Units advance one field along your road each step toward the castle at "
                        + coord(game.getBoard().getCastle().getCoordinate()) + ".";
        }
    }

    private String outcomeText(Game game, Player viewer) {
        if (game.getWinnerPlayerId() == null) {
            return "It's a tie — no unit held the castle.";
        }
        if (viewer != null && game.getWinnerPlayerId().equals(viewer.getId())) {
            return "You win!";
        }
        if (viewer != null) {
            return "You lose.";
        }
        return "Winner: player " + game.getPlayerById(game.getWinnerPlayerId()).getIndex();
    }

    private Map<String, Object> coord(HexCoordinate c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", c.x());
        m.put("y", c.y());
        return m;
    }

    private Game requireGame(String gameId) {
        Game game = gameManager.getGame(gameId);
        if (game == null) {
            throw new IllegalArgumentException("No game with id '" + gameId + "'");
        }
        return game;
    }

    private Player requirePlayer(Game game, String playerId) {
        Player player = game.getPlayerById(playerId);
        if (player == null) {
            throw new IllegalArgumentException("No player with id '" + playerId + "' in game " + game.getId());
        }
        return player;
    }
}
