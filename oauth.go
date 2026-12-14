package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

// OAuth is a deliberately minimal, in-memory "dummy" OAuth 2.0 server: just
// enough (auth code + PKCE, RFC 7591 registration, RFC 8414 metadata) for an
// MCP client to finish a handshake. Every authorization is auto-approved.
type OAuth struct {
	mu            sync.Mutex
	codes         map[string]authCode
	accessTokens  map[string]time.Time
	refreshTokens map[string]bool
}

type authCode struct {
	challenge, method string
	expires           time.Time
}

const (
	codeTTL  = 5 * time.Minute
	tokenTTL = time.Hour
)

func newOAuth() *OAuth {
	return &OAuth{codes: map[string]authCode{}, accessTokens: map[string]time.Time{}, refreshTokens: map[string]bool{}}
}

func randomToken(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}

// baseURL honours X-Forwarded-* headers set by the ingress.
func baseURL(r *http.Request) string {
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	if v := r.Header.Get("X-Forwarded-Proto"); v != "" {
		scheme = strings.TrimSpace(strings.Split(v, ",")[0])
	}
	host := r.Host
	if v := r.Header.Get("X-Forwarded-Host"); v != "" {
		host = strings.TrimSpace(strings.Split(v, ",")[0])
	}
	return scheme + "://" + host
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func (o *OAuth) authServerMetadata(w http.ResponseWriter, r *http.Request) {
	base := baseURL(r)
	writeJSON(w, http.StatusOK, map[string]any{
		"issuer":                                base,
		"authorization_endpoint":                base + "/oauth/authorize",
		"token_endpoint":                        base + "/oauth/token",
		"registration_endpoint":                 base + "/oauth/register",
		"response_types_supported":              []string{"code"},
		"grant_types_supported":                 []string{"authorization_code", "refresh_token"},
		"code_challenge_methods_supported":      []string{"S256", "plain"},
		"token_endpoint_auth_methods_supported": []string{"none", "client_secret_post", "client_secret_basic"},
		"scopes_supported":                      []string{"mcp"},
	})
}

func (o *OAuth) protectedResourceMetadata(w http.ResponseWriter, r *http.Request) {
	base := baseURL(r)
	writeJSON(w, http.StatusOK, map[string]any{
		"resource":                 base + "/mcp",
		"authorization_servers":    []string{base},
		"scopes_supported":         []string{"mcp"},
		"bearer_methods_supported": []string{"header"},
	})
}

// register accepts any client (RFC 7591) and echoes its metadata back.
func (o *OAuth) register(w http.ResponseWriter, r *http.Request) {
	req := map[string]any{}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil && !errors.Is(err, io.EOF) {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_client_metadata"})
		return
	}
	or := func(k string, def any) any {
		if v, ok := req[k]; ok && v != nil {
			return v
		}
		return def
	}
	resp := map[string]any{
		"client_id":                  randomToken(16),
		"client_id_issued_at":        time.Now().Unix(),
		"redirect_uris":              or("redirect_uris", []string{}),
		"grant_types":                or("grant_types", []string{"authorization_code", "refresh_token"}),
		"response_types":             or("response_types", []string{"code"}),
		"token_endpoint_auth_method": "none",
	}
	for _, k := range []string{"client_name", "scope"} {
		if v := req[k]; v != nil {
			resp[k] = v
		}
	}
	writeJSON(w, http.StatusCreated, resp)
}

func redirectWith(w http.ResponseWriter, r *http.Request, redirectURI string, params url.Values) {
	sep := "?"
	if strings.Contains(redirectURI, "?") {
		sep = "&"
	}
	http.Redirect(w, r, redirectURI+sep+params.Encode(), http.StatusFound)
}

func (o *OAuth) authorize(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	redirectURI := q.Get("redirect_uri")
	if strings.TrimSpace(redirectURI) == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_request", "error_description": "redirect_uri is required"})
		return
	}
	params := url.Values{}
	if q.Has("state") {
		params.Set("state", q.Get("state"))
	}
	if rt := q.Get("response_type"); rt != "" && !strings.Contains(rt, "code") {
		params.Set("error", "unsupported_response_type")
		redirectWith(w, r, redirectURI, params)
		return
	}
	method := q.Get("code_challenge_method")
	if method == "" {
		method = "plain"
	}
	code := randomToken(24)
	o.mu.Lock()
	o.codes[code] = authCode{q.Get("code_challenge"), method, time.Now().Add(codeTTL)}
	o.mu.Unlock()
	params.Set("code", code)
	redirectWith(w, r, redirectURI, params)
}

func (o *OAuth) token(w http.ResponseWriter, r *http.Request) {
	r.ParseForm()
	tokenErr := func(code, desc string) {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": code, "error_description": desc})
	}
	o.mu.Lock()
	defer o.mu.Unlock()
	switch gt := r.PostForm.Get("grant_type"); gt {
	case "authorization_code":
		c, ok := o.codes[r.PostForm.Get("code")]
		delete(o.codes, r.PostForm.Get("code"))
		if !ok || time.Now().After(c.expires) {
			tokenErr("invalid_grant", "authorization code is invalid or expired")
			return
		}
		if !verifyPKCE(c, r.PostForm.Get("code_verifier"), r.PostForm.Has("code_verifier")) {
			tokenErr("invalid_grant", "PKCE verification failed")
			return
		}
	case "refresh_token":
		if !o.refreshTokens[r.PostForm.Get("refresh_token")] {
			tokenErr("invalid_grant", "refresh token is invalid")
			return
		}
	default:
		tokenErr("unsupported_grant_type", "grant_type '"+gt+"' is not supported")
		return
	}
	access, refresh := randomToken(32), randomToken(32)
	o.accessTokens[access] = time.Now().Add(tokenTTL)
	o.refreshTokens[refresh] = true
	scope := r.PostForm.Get("scope")
	if strings.TrimSpace(scope) == "" {
		scope = "mcp"
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"access_token":  access,
		"token_type":    "Bearer",
		"expires_in":    int(tokenTTL.Seconds()),
		"refresh_token": refresh,
		"scope":         scope,
	})
}

func verifyPKCE(c authCode, verifier string, hasVerifier bool) bool {
	if strings.TrimSpace(c.challenge) == "" {
		return true // no PKCE was used
	}
	if !hasVerifier {
		return false
	}
	if strings.EqualFold(c.method, "S256") {
		sum := sha256.Sum256([]byte(verifier))
		return base64.RawURLEncoding.EncodeToString(sum[:]) == c.challenge
	}
	return verifier == c.challenge
}

func (o *OAuth) validAccessToken(authorization string) bool {
	const prefix = "bearer "
	if len(authorization) < len(prefix) || !strings.EqualFold(authorization[:len(prefix)], prefix) {
		return false
	}
	tok := strings.TrimSpace(authorization[len(prefix):])
	o.mu.Lock()
	defer o.mu.Unlock()
	exp, ok := o.accessTokens[tok]
	if ok && time.Now().After(exp) {
		delete(o.accessTokens, tok)
		return false
	}
	return ok
}
