package de.oglimmer.yatdg.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Defines the MCP tools that wrap the game and dispatches {@code tools/call} requests.
 */
@Service
public class McpToolService {

    private final McpGameService game;
    private final ObjectMapper mapper;

    public McpToolService(McpGameService game, ObjectMapper mapper) {
        this.game = game;
        this.mapper = mapper;
    }

    // --- Tool catalogue ------------------------------------------------------

    public List<Map<String, Object>> listTools() {
        List<Map<String, Object>> tools = new ArrayList<>();

        tools.add(tool("create_game",
                "Create a new game. You become player 0. Returns the gameId and your playerId. "
                        + "The game waits until a second player joins (via join_game).",
                schema(Map.of(), List.of())));

        tools.add(tool("join_game",
                "Join an existing game as player 1. Starts the deploying phase. Returns your playerId.",
                schema(Map.of("gameId", prop("string", "The id of the game to join")),
                        List.of("gameId"))));

        tools.add(tool("list_games",
                "List games that are waiting for a second player to join.",
                schema(Map.of(), List.of())));

        tools.add(tool("get_state",
                "Get the full game state. Provide your playerId to also see your hand, the legal "
                        + "deploy targets for each of your units, and whose-turn information.",
                schema(Map.of(
                        "gameId", prop("string", "The id of the game"),
                        "playerId", prop("string", "Your playerId (optional; gives a player-specific view)")),
                        List.of("gameId"))));

        tools.add(tool("deploy_unit",
                "Queue one of your hand units to be deployed at a deploy-field coordinate. The unit is "
                        + "placed on the board when the turn is processed. Use get_state to see each unit's "
                        + "validDeployTargets first.",
                schema(Map.of(
                        "gameId", prop("string", "The id of the game"),
                        "playerId", prop("string", "Your playerId"),
                        "unitId", prop("string", "The id of the hand unit to deploy"),
                        "x", prop("integer", "X coordinate of the deploy field"),
                        "y", prop("integer", "Y coordinate of the deploy field")),
                        List.of("gameId", "playerId", "unitId", "x", "y"))));

        tools.add(tool("clear_deployment",
                "Cancel a queued (not yet processed) deployment for one of your units, returning it to your hand.",
                schema(Map.of(
                        "gameId", prop("string", "The id of the game"),
                        "playerId", prop("string", "Your playerId"),
                        "unitId", prop("string", "The id of the unit whose queued deployment to clear")),
                        List.of("gameId", "playerId", "unitId"))));

        tools.add(tool("end_turn",
                "End your turn for this round. When both players have ended, the turn is processed "
                        + "(units move and battles resolve) and a new round begins, or the game finishes.",
                schema(Map.of(
                        "gameId", prop("string", "The id of the game"),
                        "playerId", prop("string", "Your playerId")),
                        List.of("gameId", "playerId"))));

        return tools;
    }

    // --- Dispatch ------------------------------------------------------------

    /** Handle a {@code tools/call} params node, returning an MCP tool result map. */
    public Map<String, Object> callTool(JsonNode params) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        try {
            Object result = switch (name) {
                case "create_game" -> game.createGame();
                case "join_game" -> game.joinGame(reqStr(args, "gameId"));
                case "list_games" -> game.listWaitingGames();
                case "get_state" -> game.getState(reqStr(args, "gameId"), optStr(args, "playerId"));
                case "deploy_unit" -> game.deployUnit(reqStr(args, "gameId"), reqStr(args, "playerId"),
                        reqStr(args, "unitId"), reqInt(args, "x"), reqInt(args, "y"));
                case "clear_deployment" -> game.clearDeployment(reqStr(args, "gameId"),
                        reqStr(args, "playerId"), reqStr(args, "unitId"));
                case "end_turn" -> game.endTurn(reqStr(args, "gameId"), reqStr(args, "playerId"));
                default -> throw new IllegalArgumentException("Unknown tool: " + name);
            };
            return success(toJson(result));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return error(e.getMessage());
        } catch (Exception e) {
            return error("Unexpected error: " + e.getMessage());
        }
    }

    // --- Result helpers ------------------------------------------------------

    private Map<String, Object> success(String text) {
        return Map.of(
                "content", List.of(Map.of("type", "text", "text", text)),
                "isError", false);
    }

    private Map<String, Object> error(String message) {
        return Map.of(
                "content", List.of(Map.of("type", "text", "text", "Error: " + message)),
                "isError", true);
    }

    private String toJson(Object value) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return String.valueOf(value);
        }
    }

    // --- Argument helpers ----------------------------------------------------

    private String reqStr(JsonNode args, String field) {
        JsonNode n = args.get(field);
        if (n == null || n.isNull() || n.asText().isBlank()) {
            throw new IllegalArgumentException("Missing required parameter: " + field);
        }
        return n.asText();
    }

    private String optStr(JsonNode args, String field) {
        JsonNode n = args.get(field);
        return (n == null || n.isNull()) ? null : n.asText();
    }

    private int reqInt(JsonNode args, String field) {
        JsonNode n = args.get(field);
        if (n != null) {
            if (n.isNumber()) {
                return n.asInt();
            }
            if (n.isTextual()) {
                try {
                    return Integer.parseInt(n.asText().trim());
                } catch (NumberFormatException ignored) {
                    // fall through to error
                }
            }
        }
        throw new IllegalArgumentException("Missing or invalid integer parameter: " + field);
    }

    // --- Schema helpers ------------------------------------------------------

    private Map<String, Object> tool(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", description);
        m.put("inputSchema", inputSchema);
        return m;
    }

    private Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "object");
        m.put("properties", properties);
        m.put("required", required);
        return m;
    }

    private Map<String, Object> prop(String type, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("description", description);
        return m;
    }
}
