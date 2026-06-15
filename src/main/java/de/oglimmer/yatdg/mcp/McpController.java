package de.oglimmer.yatdg.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Model Context Protocol endpoint (JSON-RPC 2.0 over the Streamable HTTP transport).
 *
 * <p>Implements the request/response subset of MCP: {@code initialize}, {@code ping},
 * {@code tools/list}, {@code tools/call}, plus empty {@code resources}/{@code prompts}
 * lists and notification handling. Server-initiated streaming (GET SSE) is not offered.
 * Access requires a Bearer token issued by the bundled dummy OAuth server.
 */
@RestController
public class McpController {

    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final String SERVER_NAME = "yatdg-mcp";
    private static final String SERVER_VERSION = "1.0.0";

    private static final String INSTRUCTIONS = """
            YATDG is a two-player turn-based hex strategy game. Deploy fantasy units that march \
            along roads toward the central castle; hold the castle to win.

            Typical flow:
              1. create_game  -> returns gameId and your playerId (player 0).
              2. join_game    -> a second player (possibly you, to play both sides) takes player 1.
              3. get_state    -> inspect the board, your hand, and each unit's validDeployTargets.
              4. deploy_unit  -> queue units onto deploy fields (repeat as desired).
              5. end_turn     -> when both players end, movement and battles resolve automatically.
              6. Poll get_state until the phase returns to DEPLOYING (next round) or FINISHED.""";

    private final ObjectMapper mapper;
    private final OAuthService oauth;
    private final McpToolService tools;

    public McpController(ObjectMapper mapper, OAuthService oauth, McpToolService tools) {
        this.mapper = mapper;
        this.oauth = oauth;
        this.tools = tools;
    }

    // No `produces` restriction: the Streamable HTTP client sends
    // `Accept: application/json, text/event-stream` and we negotiate the reply ourselves.
    // Pinning `produces` would make Spring answer an SSE-only Accept with 406 Not Acceptable.
    @PostMapping("/mcp")
    public ResponseEntity<?> handle(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = HttpHeaders.ACCEPT, required = false) String accept,
            @RequestBody JsonNode body) {

        if (!isAuthorized(authorization)) {
            return unauthorized();
        }

        boolean wasArray = body != null && body.isArray();
        List<Object> responses = new ArrayList<>();
        if (wasArray) {
            for (JsonNode element : body) {
                Object response = handleOne(element);
                if (response != null) {
                    responses.add(response);
                }
            }
        } else {
            Object response = handleOne(body);
            if (response != null) {
                responses.add(response);
            }
        }

        // Notifications only (or empty batch): nothing to return.
        if (responses.isEmpty()) {
            return ResponseEntity.accepted().build();
        }

        // Claude's transport expects the JSON-RPC reply framed as a Server-Sent Event.
        // Honour that when the client accepts text/event-stream; otherwise return plain JSON.
        if (acceptsEventStream(accept)) {
            StringBuilder sse = new StringBuilder();
            for (Object response : responses) {
                sse.append("event: message\ndata: ").append(toJson(response)).append("\n\n");
            }
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_EVENT_STREAM)
                    .body(sse.toString());
        }

        Object body0 = wasArray ? responses : responses.get(0);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body0);
    }

    private boolean acceptsEventStream(String accept) {
        return accept != null && accept.toLowerCase().contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":\"serialization error\"}}";
        }
    }

    /** Streamable HTTP allows a GET to open an SSE stream; we do not push, so signal 405. */
    @GetMapping("/mcp")
    public ResponseEntity<?> get(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (!isAuthorized(authorization)) {
            return unauthorized();
        }
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    /** Session teardown — we are stateless, so just acknowledge. */
    @DeleteMapping("/mcp")
    public ResponseEntity<?> delete() {
        return ResponseEntity.noContent().build();
    }

    // --- JSON-RPC handling ---------------------------------------------------

    private Object handleOne(JsonNode request) {
        if (request == null || !request.hasNonNull("method")) {
            return jsonRpcError(request == null ? null : request.get("id"), -32600, "Invalid Request");
        }
        JsonNode idNode = request.get("id");
        boolean isNotification = idNode == null || idNode.isNull();
        String method = request.path("method").asText("");

        try {
            // Notifications (e.g. notifications/initialized) require no response.
            if (method.startsWith("notifications/")) {
                return null;
            }

            Object result = switch (method) {
                case "initialize" -> initializeResult(request.path("params"));
                case "ping" -> Map.of();
                case "tools/list" -> Map.of("tools", tools.listTools());
                case "tools/call" -> tools.callTool(request.path("params"));
                case "resources/list" -> Map.of("resources", List.of());
                case "resources/templates/list" -> Map.of("resourceTemplates", List.of());
                case "prompts/list" -> Map.of("prompts", List.of());
                default -> null;
            };

            if (result == null) {
                return isNotification ? null : jsonRpcError(idNode, -32601, "Method not found: " + method);
            }
            return isNotification ? null : jsonRpcResult(idNode, result);
        } catch (Exception e) {
            return isNotification ? null : jsonRpcError(idNode, -32603, "Internal error: " + e.getMessage());
        }
    }

    private Map<String, Object> initializeResult(JsonNode params) {
        String protocolVersion = params.path("protocolVersion").asText(PROTOCOL_VERSION);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", protocolVersion);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of("name", SERVER_NAME, "version", SERVER_VERSION));
        result.put("instructions", INSTRUCTIONS);
        return result;
    }

    private Map<String, Object> jsonRpcResult(JsonNode id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private Map<String, Object> jsonRpcError(JsonNode id, int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", Map.of("code", code, "message", message));
        return response;
    }

    // --- Authorization -------------------------------------------------------

    private boolean isAuthorized(String authorization) {
        if (authorization == null) {
            return false;
        }
        String prefix = "Bearer ";
        if (!authorization.regionMatches(true, 0, prefix, 0, prefix.length())) {
            return false;
        }
        return oauth.isValidAccessToken(authorization.substring(prefix.length()).trim());
    }

    private ResponseEntity<?> unauthorized() {
        String base = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String resourceMetadata = base + "/.well-known/oauth-protected-resource";
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer resource_metadata=\"" + resourceMetadata + "\"")
                .body(Map.of("error", "invalid_token",
                        "error_description", "A valid Bearer access token is required"));
    }
}
