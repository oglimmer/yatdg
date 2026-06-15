package de.oglimmer.yatdg.mcp;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A deliberately minimal, in-memory "dummy" OAuth 2.0 authorization server.
 *
 * <p>It implements just enough of RFC 6749 (authorization code + PKCE), RFC 7591
 * (dynamic client registration) and RFC 8414 (server metadata) for an MCP client such
 * as Claude to complete an OAuth handshake. There is no real user authentication —
 * every authorization request is auto-approved. This exists only so the MCP endpoint
 * can be registered as an authenticated remote MCP server.
 */
@Service
public class OAuthService {

    /** A pending authorization code awaiting exchange at the token endpoint. */
    public record AuthCode(String clientId, String redirectUri, String codeChallenge,
                           String codeChallengeMethod, long expiresAt) {}

    private static final long CODE_TTL_MS = 5 * 60_000L;
    private static final long TOKEN_TTL_MS = 60 * 60_000L;

    private final Map<String, Map<String, Object>> clients = new ConcurrentHashMap<>();
    private final Map<String, AuthCode> codes = new ConcurrentHashMap<>();
    private final Map<String, Long> accessTokens = new ConcurrentHashMap<>();   // token -> expiry (epoch ms)
    private final Map<String, Boolean> refreshTokens = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public String randomToken(int bytes) {
        byte[] buf = new byte[bytes];
        random.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /** Register a client (RFC 7591). Accepts anything and echoes the relevant metadata back. */
    public Map<String, Object> registerClient(Map<String, Object> request) {
        if (request == null) {
            request = Map.of();
        }
        String clientId = randomToken(16);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("client_id", clientId);
        response.put("client_id_issued_at", Instant.now().getEpochSecond());
        response.put("redirect_uris", request.getOrDefault("redirect_uris", List.of()));
        response.put("grant_types", request.getOrDefault("grant_types",
                List.of("authorization_code", "refresh_token")));
        response.put("response_types", request.getOrDefault("response_types", List.of("code")));
        // Public client — no secret required (we never validate it anyway).
        response.put("token_endpoint_auth_method", "none");
        if (request.get("client_name") != null) {
            response.put("client_name", request.get("client_name"));
        }
        if (request.get("scope") != null) {
            response.put("scope", request.get("scope"));
        }
        clients.put(clientId, response);
        return response;
    }

    public String createAuthCode(String clientId, String redirectUri, String codeChallenge, String method) {
        String code = randomToken(24);
        codes.put(code, new AuthCode(clientId, redirectUri, codeChallenge, method,
                System.currentTimeMillis() + CODE_TTL_MS));
        return code;
    }

    /** Look up and remove an authorization code; returns null if unknown or expired. */
    public AuthCode consumeCode(String code) {
        if (code == null) {
            return null;
        }
        AuthCode c = codes.remove(code);
        if (c == null || c.expiresAt() < System.currentTimeMillis()) {
            return null;
        }
        return c;
    }

    public Map<String, Object> issueTokens(String scope) {
        String access = randomToken(32);
        String refresh = randomToken(32);
        accessTokens.put(access, System.currentTimeMillis() + TOKEN_TTL_MS);
        refreshTokens.put(refresh, Boolean.TRUE);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("access_token", access);
        response.put("token_type", "Bearer");
        response.put("expires_in", TOKEN_TTL_MS / 1000);
        response.put("refresh_token", refresh);
        response.put("scope", scope == null || scope.isBlank() ? "mcp" : scope);
        return response;
    }

    public boolean isValidRefreshToken(String token) {
        return token != null && refreshTokens.containsKey(token);
    }

    public boolean isValidAccessToken(String token) {
        if (token == null) {
            return false;
        }
        Long expiry = accessTokens.get(token);
        if (expiry == null) {
            return false;
        }
        if (expiry < System.currentTimeMillis()) {
            accessTokens.remove(token);
            return false;
        }
        return true;
    }

    /** Verify the PKCE code_verifier against the challenge stored with the auth code. */
    public boolean verifyPkce(AuthCode authCode, String codeVerifier) {
        if (authCode.codeChallenge() == null || authCode.codeChallenge().isBlank()) {
            return true; // no PKCE was used
        }
        if (codeVerifier == null) {
            return false;
        }
        String method = authCode.codeChallengeMethod();
        if (method == null || "S256".equalsIgnoreCase(method)) {
            return sha256Base64Url(codeVerifier).equals(authCode.codeChallenge());
        }
        // "plain"
        return codeVerifier.equals(authCode.codeChallenge());
    }

    private String sha256Base64Url(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
