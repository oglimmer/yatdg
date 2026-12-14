package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
)

func TestResumeOnlyActivePlayer(t *testing.T) {
	s := newServer()
	g := s.createGame(true)
	handler := s.routes("admin", "admin")
	active := func(id string) bool {
		url := "/games/" + g.ID + "/play?playerId=" + id
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, httptest.NewRequest(http.MethodHead, url, nil))
		return w.Header().Get("X-Game-Active") == "true"
	}
	if !active(g.Players[0].ID) || active(g.Players[1].ID) || active("unknown") {
		t.Fatal("only a human player should have a resumable game")
	}
	g.Phase = Finished
	if active(g.Players[0].ID) {
		t.Fatal("finished match offered for resume")
	}
}

func TestBrowserUndoDeployment(t *testing.T) {
	s := newServer()
	g := s.createGame(true)
	ts := httptest.NewServer(s.routes("admin", "admin"))
	defer ts.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	url := "ws" + strings.TrimPrefix(ts.URL, "http") + "/ws?gameId=" + g.ID + "&playerId=" + g.Players[0].ID
	c, _, err := websocket.Dial(ctx, url, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer c.CloseNow()

	next := func(action, id string) StateDTO {
		t.Helper()
		if action != "" {
			data, _ := json.Marshal(clientMsg{Type: action, UIElementID: id})
			if err := c.Write(ctx, websocket.MessageText, data); err != nil {
				t.Fatal(err)
			}
		}
		_, data, err := c.Read(ctx)
		if err != nil {
			t.Fatal(err)
		}
		var msg struct {
			Type string
			Data StateDTO
		}
		if err := json.Unmarshal(data, &msg); err != nil || msg.Type != "STATE" {
			t.Fatalf("expected browser state, got %s", data)
		}
		return msg.Data
	}
	initial := next("", "")
	if !initial.VsComputer || !initial.OpponentConnected || len(initial.Units) != 0 {
		t.Fatal("expected a computer opponent with its queued units hidden")
	}
	archer := initial.HandUnits[2]
	selected := next("select", archer.ID)
	choices := 0
	for _, f := range selected.Fields {
		if f.Selectable {
			choices++
			if f.Road != DeadEndRoad || f.Owner != selected.PlayerIndex {
				t.Fatal("only your side road should be available on round one")
			}
		}
	}
	if choices != 1 {
		t.Fatalf("expected one deployment flag, got %d", choices)
	}
	queued := next("select", "field_0_7")
	if len(queued.Units) != 1 || queued.Units[0].ID != archer.ID || queued.HandUnits[2].Area != "QUEUED" {
		t.Fatal("missing queued unit")
	}
	undo := next("clear", archer.ID)
	if len(undo.Units) != 0 || !undo.HandUnits[2].Selectable || undo.SelectedUnitID != nil {
		t.Fatal("undo should free the road and return the card")
	}
}

func TestOnlyLastTabDisconnectsPlayer(t *testing.T) {
	h := newHub()
	first, second := h.add("player"), h.add("player")
	if h.remove("player", first) {
		t.Fatal("player still connected in a second tab")
	}
	if !h.remove("player", second) {
		t.Fatal("player disconnected after closing all tabs")
	}
}

func TestBrowserBattleTiming(t *testing.T) {
	s := newServer()
	g := newGame()
	p := g.Players[0]
	key := g.ID + "/" + p.ID
	out := s.hub.add(key)
	defer s.hub.remove(key, out)

	events := []BattleEvent{
		{AttackerID: "a", TargetID: "b", Type: "MELEE", Damage: 4},
		{AttackerID: "b", TargetID: "a", Type: "MELEE", Damage: 7},
	}
	s.sendToAll(g, "BATTLE", events)
	var msg struct {
		Type     string        `json:"type"`
		ImpactMs *int64        `json:"impactMs"`
		Data     []BattleEvent `json:"data"`
	}
	select {
	case raw := <-out:
		if err := json.Unmarshal(raw, &msg); err != nil {
			t.Fatal(err)
		}
	default:
		t.Fatal("no battle sent to browser")
	}
	if msg.Type != "BATTLE" || msg.ImpactMs == nil || *msg.ImpactMs != impactDelay().Milliseconds() {
		t.Fatal("missing or incorrect volley timing")
	}
	if len(msg.Data) != 2 || msg.Data[0] != events[0] || msg.Data[1] != events[1] {
		t.Fatal("simultaneous hits must reach the renderer in a single volley")
	}
}
