package de.oglimmer.yatdg.mcp;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dummy OAuth 2.0 authorization-server endpoints that let an MCP client (e.g. Claude)
 * perform a complete OAuth handshake before talking to {@code /mcp}. Discovery follows
 * RFC 8414 / RFC 9728; client registration follows RFC 7591; the authorize endpoint
 * auto-approves every request (no real login).
 */
@RestController
public class OAuthController {

    private final OAuthService oauth;

    public OAuthController(OAuthService oauth) {
        this.oauth = oauth;
    }

    private String baseUrl() {
        // Honours X-Forwarded-* headers when server.forward-headers-strategy=framework.
        String base = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    // --- Discovery -----------------------------------------------------------

    /** RFC 8414 authorization server metadata. */
    @GetMapping({"/.well-known/oauth-authorization-server",
            "/.well-known/oauth-authorization-server/**"})
    public Map<String, Object> authorizationServerMetadata() {
        String base = baseUrl();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("issuer", base);
        meta.put("authorization_endpoint", base + "/oauth/authorize");
        meta.put("token_endpoint", base + "/oauth/token");
        meta.put("registration_endpoint", base + "/oauth/register");
        meta.put("response_types_supported", List.of("code"));
        meta.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        meta.put("code_challenge_methods_supported", List.of("S256", "plain"));
        meta.put("token_endpoint_auth_methods_supported",
                List.of("none", "client_secret_post", "client_secret_basic"));
        meta.put("scopes_supported", List.of("mcp"));
        return meta;
    }

    /** RFC 9728 protected resource metadata — points the client at this authorization server. */
    @GetMapping({"/.well-known/oauth-protected-resource",
            "/.well-known/oauth-protected-resource/**"})
    public Map<String, Object> protectedResourceMetadata() {
        String base = baseUrl();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("resource", base + "/mcp");
        meta.put("authorization_servers", List.of(base));
        meta.put("scopes_supported", List.of("mcp"));
        meta.put("bearer_methods_supported", List.of("header"));
        return meta;
    }

    // --- Dynamic client registration (RFC 7591) ------------------------------

    @PostMapping("/oauth/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody(required = false) Map<String, Object> body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(oauth.registerClient(body));
    }

    // --- Authorization endpoint ---------------------------------------------

    @GetMapping("/oauth/authorize")
    public ResponseEntity<Object> authorize(@RequestParam Map<String, String> params) {
        String redirectUri = params.get("redirect_uri");
        if (redirectUri == null || redirectUri.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_request",
                    "error_description", "redirect_uri is required"));
        }
        String responseType = params.get("response_type");
        if (responseType != null && !responseType.contains("code")) {
            return redirectError(redirectUri, params.get("state"), "unsupported_response_type");
        }

        // Auto-approve: there is no real user to authenticate.
        String code = oauth.createAuthCode(
                params.get("client_id"),
                redirectUri,
                params.get("code_challenge"),
                params.getOrDefault("code_challenge_method", "plain"));

        StringBuilder location = new StringBuilder(redirectUri);
        location.append(redirectUri.contains("?") ? '&' : '?');
        location.append("code=").append(enc(code));
        String state = params.get("state");
        if (state != null) {
            location.append("&state=").append(enc(state));
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location.toString())).build();
    }

    // --- Token endpoint ------------------------------------------------------

    @PostMapping(value = "/oauth/token",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(@RequestParam Map<String, String> params) {
        String grantType = params.get("grant_type");

        if ("authorization_code".equals(grantType)) {
            OAuthService.AuthCode authCode = oauth.consumeCode(params.get("code"));
            if (authCode == null) {
                return tokenError("invalid_grant", "authorization code is invalid or expired");
            }
            if (!oauth.verifyPkce(authCode, params.get("code_verifier"))) {
                return tokenError("invalid_grant", "PKCE verification failed");
            }
            return ResponseEntity.ok(oauth.issueTokens(params.get("scope")));
        }

        if ("refresh_token".equals(grantType)) {
            if (!oauth.isValidRefreshToken(params.get("refresh_token"))) {
                return tokenError("invalid_grant", "refresh token is invalid");
            }
            return ResponseEntity.ok(oauth.issueTokens(params.get("scope")));
        }

        return tokenError("unsupported_grant_type", "grant_type '" + grantType + "' is not supported");
    }

    // --- helpers -------------------------------------------------------------

    private ResponseEntity<Map<String, Object>> tokenError(String error, String description) {
        return ResponseEntity.badRequest()
                .body(Map.of("error", error, "error_description", description));
    }

    private ResponseEntity<Object> redirectError(String redirectUri, String state, String error) {
        StringBuilder location = new StringBuilder(redirectUri);
        location.append(redirectUri.contains("?") ? '&' : '?');
        location.append("error=").append(enc(error));
        if (state != null) {
            location.append("&state=").append(enc(state));
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location.toString())).build();
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
