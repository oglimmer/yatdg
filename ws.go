package main

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"sync"
	"time"

	"github.com/coder/websocket"
)

// Hub routes messages to the open sockets of each "gameID/playerID".
type Hub struct {
	mu    sync.Mutex
	conns map[string]map[chan []byte]struct{}
}

func newHub() *Hub { return &Hub{conns: map[string]map[chan []byte]struct{}{}} }

func (h *Hub) add(key string) chan []byte {
	ch := make(chan []byte, 64)
	h.mu.Lock()
	if h.conns[key] == nil {
		h.conns[key] = map[chan []byte]struct{}{}
	}
	h.conns[key][ch] = struct{}{}
	h.mu.Unlock()
	return ch
}

// remove returns true when the player's last browser tab disconnects.
func (h *Hub) remove(key string, ch chan []byte) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	delete(h.conns[key], ch)
	if len(h.conns[key]) == 0 {
		delete(h.conns, key)
		return true
	}
	return false
}

func (h *Hub) send(key string, msg []byte) {
	h.mu.Lock()
	defer h.mu.Unlock()
	for ch := range h.conns[key] {
		select {
		case ch <- msg:
		default: // shortcut: drops a message for a stuck client; every STATE is a full snapshot, so the next one heals it
		}
	}
}

type clientMsg struct {
	Type        string `json:"type"` // "select", "clear" or "endturn"
	UIElementID string `json:"uiElementId"`
}

// handleWS serves /ws?gameId=..&playerId=.. for one player's browser tab.
func (s *Server) handleWS(w http.ResponseWriter, r *http.Request) {
	g := s.game(r.URL.Query().Get("gameId"))
	if g == nil {
		http.Error(w, "game not found", http.StatusNotFound)
		return
	}
	g.mu.Lock()
	p := g.PlayerByID(r.URL.Query().Get("playerId"))
	g.mu.Unlock()
	if p == nil {
		http.Error(w, "player not found", http.StatusNotFound)
		return
	}

	c, err := websocket.Accept(w, r, nil)
	if err != nil {
		return
	}
	defer c.CloseNow()
	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()

	key := g.ID + "/" + p.ID
	out := s.hub.add(key)
	go writeLoop(ctx, cancel, c, out)

	g.mu.Lock()
	p.Connected = true
	if opp := g.Opponent(p.Index); opp != nil {
		s.send(g, opp, "OPPONENT_STATUS", map[string]bool{"connected": true})
	}
	s.sendStateToAll(g) // also tells player 0 when player 1 joined
	g.mu.Unlock()
	slog.Info("player connected", "game", g.ID, "player", p.Index)

	defer func() {
		g.mu.Lock()
		if !s.hub.remove(key, out) {
			g.mu.Unlock()
			return
		}
		p.Connected = false
		if opp := g.Opponent(p.Index); opp != nil {
			s.send(g, opp, "OPPONENT_STATUS", map[string]bool{"connected": false})
		}
		g.mu.Unlock()
		slog.Info("player disconnected", "game", g.ID, "player", p.Index)
	}()

	for {
		var msg clientMsg
		_, data, err := c.Read(ctx)
		if err != nil {
			return
		}
		if json.Unmarshal(data, &msg) != nil {
			continue
		}
		g.mu.Lock()
		if g.Phase == Deploying && !p.Done {
			switch msg.Type {
			case "select":
				handleSelect(g, p, msg.UIElementID)
				s.sendState(g, p)
			case "clear":
				if clearDeployment(p, msg.UIElementID) == nil {
					p.SelectedUnitID = ""
				}
				s.sendState(g, p)
			case "endturn":
				s.endTurn(g, p)
			}
		}
		g.mu.Unlock()
	}
}

// writeLoop sends queued messages and pings so proxies keep the socket open.
func writeLoop(ctx context.Context, cancel context.CancelFunc, c *websocket.Conn, out chan []byte) {
	defer cancel()
	ping := time.NewTicker(25 * time.Second)
	defer ping.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case msg := <-out:
			wctx, done := context.WithTimeout(ctx, 10*time.Second)
			err := c.Write(wctx, websocket.MessageText, msg)
			done()
			if err != nil {
				return
			}
		case <-ping.C:
			pctx, done := context.WithTimeout(ctx, 10*time.Second)
			err := c.Ping(pctx)
			done()
			if err != nil {
				return
			}
		}
	}
}
