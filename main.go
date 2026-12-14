package main

import (
	"cmp"
	"context"
	"crypto/subtle"
	"embed"
	"html/template"
	"io/fs"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"slices"
	"strings"
	"syscall"
	"time"
)

//go:embed web
var webFS embed.FS

//go:embed VERSION
var version string

var templates = template.Must(template.ParseFS(webFS, "web/templates/*.html"))

func main() {
	s := newServer()
	srv := &http.Server{
		Addr:              ":" + cmp.Or(os.Getenv("PORT"), "8080"),
		Handler:           s.routes(cmp.Or(os.Getenv("YATDG_ADMIN_USERNAME"), "admin"), cmp.Or(os.Getenv("YATDG_ADMIN_PASSWORD"), "admin")),
		ReadHeaderTimeout: 10 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		<-ctx.Done()
		shutdown, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		srv.Shutdown(shutdown)
	}()

	slog.Info("listening", "addr", srv.Addr)
	if err := srv.ListenAndServe(); err != http.ErrServerClosed {
		slog.Error("server stopped", "err", err)
		os.Exit(1)
	}
}

func (s *Server) routes(adminUser, adminPass string) http.Handler {
	mux := http.NewServeMux()
	static, _ := fs.Sub(webFS, "web/static")
	mux.Handle("GET /css/", http.FileServerFS(static))
	mux.Handle("GET /js/", http.FileServerFS(static))
	mux.Handle("GET /art/", http.FileServerFS(static))
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) { w.Write([]byte("ok")) })

	// Lobby and game pages
	mux.HandleFunc("GET /{$}", func(w http.ResponseWriter, r *http.Request) {
		render(w, "lobby.html", strings.TrimSpace(version))
	})
	mux.HandleFunc("GET /api/games", func(w http.ResponseWriter, r *http.Request) {
		out := []map[string]string{}
		for _, g := range s.waitingGames() {
			out = append(out, map[string]string{"id": g.ID})
		}
		writeJSON(w, http.StatusOK, out)
	})
	mux.HandleFunc("POST /games", func(w http.ResponseWriter, r *http.Request) {
		g := s.createGame(false)
		http.Redirect(w, r, "/games/"+g.ID+"/play?playerId="+g.Players[0].ID, http.StatusSeeOther)
	})
	mux.HandleFunc("POST /games/vs-computer", func(w http.ResponseWriter, r *http.Request) {
		g := s.createGame(true)
		http.Redirect(w, r, "/games/"+g.ID+"/play?playerId="+g.Players[0].ID, http.StatusSeeOther)
	})
	mux.HandleFunc("POST /games/{id}/join", func(w http.ResponseWriter, r *http.Request) {
		g, p, err := s.joinGame(r.PathValue("id"))
		if err != nil {
			http.Error(w, err.Error(), http.StatusConflict)
			return
		}
		http.Redirect(w, r, "/games/"+g.ID+"/play?playerId="+p.ID, http.StatusSeeOther)
	})
	mux.HandleFunc("GET /games/{id}/play", func(w http.ResponseWriter, r *http.Request) {
		playerID := r.URL.Query().Get("playerId")
		if playerID == "" {
			http.Error(w, "playerId is required", http.StatusBadRequest)
			return
		}
		g := s.game(r.PathValue("id"))
		if g == nil {
			http.Redirect(w, r, "/", http.StatusFound)
			return
		}
		g.mu.Lock()
		player := g.PlayerByID(playerID)
		valid := player != nil && !player.AI
		active := g.Phase != Finished
		g.mu.Unlock()
		if !valid {
			http.Redirect(w, r, "/", http.StatusFound)
			return
		}
		if active {
			w.Header().Set("X-Game-Active", "true")
		}
		w.Header().Set("Cache-Control", "no-store")
		if r.Method == http.MethodHead {
			return
		}
		render(w, "game.html", map[string]string{"GameID": r.PathValue("id"), "PlayerID": playerID})
	})
	mux.HandleFunc("GET /ws", s.handleWS)

	// Admin
	admin := func(h http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			u, p, ok := r.BasicAuth()
			if !ok || subtle.ConstantTimeCompare([]byte(u), []byte(adminUser)) != 1 ||
				subtle.ConstantTimeCompare([]byte(p), []byte(adminPass)) != 1 {
				w.Header().Set("WWW-Authenticate", `Basic realm="yatdg admin"`)
				http.Error(w, "unauthorized", http.StatusUnauthorized)
				return
			}
			h(w, r)
		}
	}
	mux.HandleFunc("GET /admin", admin(s.adminPage))
	mux.HandleFunc("POST /admin/games/{id}/delete", admin(func(w http.ResponseWriter, r *http.Request) {
		s.removeGame(r.PathValue("id"))
		http.Redirect(w, r, "/admin", http.StatusSeeOther)
	}))

	// MCP + dummy OAuth
	o := s.oauth
	for _, p := range []string{"/.well-known/oauth-authorization-server", "/.well-known/oauth-authorization-server/{rest...}"} {
		mux.HandleFunc("GET "+p, o.authServerMetadata)
	}
	for _, p := range []string{"/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/{rest...}"} {
		mux.HandleFunc("GET "+p, o.protectedResourceMetadata)
	}
	mux.HandleFunc("POST /oauth/register", o.register)
	mux.HandleFunc("GET /oauth/authorize", o.authorize)
	mux.HandleFunc("POST /oauth/token", o.token)
	mux.HandleFunc("POST /mcp", s.handleMCP)
	mux.HandleFunc("GET /mcp", s.handleMCPGet)
	mux.HandleFunc("DELETE /mcp", func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusNoContent) })
	return mux
}

func render(w http.ResponseWriter, name string, data any) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	if err := templates.ExecuteTemplate(w, name, data); err != nil {
		slog.Error("render", "template", name, "err", err)
	}
}

type adminPlayer struct {
	ShortID   string
	Connected bool
	Units     int
	Score     int
}

type adminGame struct {
	ID, Phase, Winner string
	TurnNo            int
	Players           [2]*adminPlayer
}

func short(id string) string { return id[:min(8, len(id))] + "…" }

func (s *Server) adminPage(w http.ResponseWriter, r *http.Request) {
	var games []adminGame
	for _, g := range s.allGames() {
		g.mu.Lock()
		ag := adminGame{ID: g.ID, Phase: string(g.Phase), TurnNo: g.TurnNo + 1}
		if g.WinnerID != "" {
			ag.Winner = short(g.WinnerID)
		}
		for i, p := range g.Players {
			if p != nil {
				ag.Players[i] = &adminPlayer{short(p.ID), p.Connected, len(p.Units), p.Score}
			}
		}
		g.mu.Unlock()
		games = append(games, ag)
	}
	slices.SortFunc(games, func(a, b adminGame) int { return cmp.Compare(a.ID, b.ID) })
	render(w, "admin.html", games)
}
