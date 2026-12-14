package main

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
)

func aiGame(turnNo int) (*Game, *Player) {
	g := newGame()
	p := g.addSecondPlayer(true)
	g.TurnNo = turnNo
	return g, p
}

func placeOnBoard(p *Player, t *UnitType, pos Hex, hp int) {
	u := newUnit(t, p.Index)
	u.Area, u.Pos, u.HP = AreaBoard, pos, hp
	p.Units = append(p.Units, u)
}

func decisionFor(t *testing.T, g *Game, ds []Decision, dt DeployType) Decision {
	t.Helper()
	for _, d := range ds {
		if g.Board.Field(d.Field).DeployType == dt {
			return d
		}
	}
	t.Fatalf("no deployment to %s", dt)
	return Decision{}
}

// --- AI strategy (ported from AiStrategyTest) ---

func TestAITurn0DeploysWizardToDeadEndOnly(t *testing.T) {
	g, p := aiGame(0)
	ds := decideDeployments(g, p)
	if len(ds) != 1 || g.Board.Field(ds[0].Field).DeployType != DeadEndRoad || p.Unit(ds[0].UnitID).Type != Wizard {
		t.Fatalf("got %+v", ds)
	}
}

func TestAITurn1SeizesCastleWithSwordman(t *testing.T) {
	g, p := aiGame(1)
	ds := decideDeployments(g, p)
	if len(ds) != 2 {
		t.Fatalf("want 2 decisions, got %d", len(ds))
	}
	if typ := p.Unit(decisionFor(t, g, ds, MainRoad).UnitID).Type; typ != Swordman {
		t.Errorf("main road: %s", typ.Name)
	}
	if typ := p.Unit(decisionFor(t, g, ds, DeadEndRoad).UnitID).Type; typ != Wizard {
		t.Errorf("dead end: %s", typ.Name)
	}
}

func TestAIAnchorHealthDecidesMainRoadPick(t *testing.T) {
	for hp, want := range map[int]*UnitType{40: Archer, 5: Swordman} {
		g, p := aiGame(2)
		placeOnBoard(p, Swordman, g.Board.castle.Pos, hp)
		if got := p.Unit(decisionFor(t, g, decideDeployments(g, p), MainRoad).UnitID).Type; got != want {
			t.Errorf("anchor hp %d: got %s, want %s", hp, got.Name, want.Name)
		}
	}
}

func TestAIDecisionsPassRealValidation(t *testing.T) {
	g, p := aiGame(1)
	ds := decideDeployments(g, p)
	for _, d := range ds {
		handleSelect(g, p, d.UnitID)
		handleSelect(g, p, "field_"+itoa(d.Field.X)+"_"+itoa(d.Field.Y))
		if np := p.Unit(d.UnitID).NextPoint; np == nil || *np != d.Field {
			t.Fatalf("deployment %+v rejected", d)
		}
	}
	if ds[0].UnitID == ds[1].UnitID {
		t.Fatal("same unit queued twice")
	}
}

func itoa(i int) string { b, _ := json.Marshal(i); return string(b) }

// --- Win condition (ported from WinConditionTest) ---

func TestGamePlaysExactlyTenRounds(t *testing.T) {
	g8, _ := aiGame(8)
	g9, _ := aiGame(9)
	if checkGameEnd(g8) || !checkGameEnd(g9) {
		t.Fatal("round 10 (turnNo 9) must be the last")
	}
}

func TestCastleDecidesWinner(t *testing.T) {
	sole, _ := aiGame(9)
	placeOnBoard(sole.Players[1], Swordman, sole.Board.castle.Pos, 40)
	checkGameEnd(sole)
	if sole.WinnerID != sole.Players[1].ID {
		t.Error("sole castle holder must win")
	}

	contested, _ := aiGame(9)
	placeOnBoard(contested.Players[0], Swordman, contested.Board.castle.Pos, 40)
	placeOnBoard(contested.Players[1], Swordman, contested.Board.castle.Pos, 40)
	checkGameEnd(contested)
	if contested.WinnerID != "" {
		t.Error("contested castle must be a tie")
	}

	empty, _ := aiGame(9)
	checkGameEnd(empty)
	if empty.WinnerID != "" {
		t.Error("empty castle must be a tie")
	}
}

// --- Whole server: browser vs computer over WebSocket, and MCP via OAuth ---

func TestBrowserGameVsComputerOverWebSocket(t *testing.T) {
	stepDelay = 0
	s := newServer()
	ts := httptest.NewServer(s.routes("admin", "admin"))
	defer ts.Close()

	jar, _ := cookiejar.New(nil)
	client := &http.Client{Jar: jar}
	resp, err := client.Post(ts.URL+"/games/vs-computer", "", nil)
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("create: %v %v", err, resp.Status)
	}
	page, _ := io.ReadAll(resp.Body)
	q := resp.Request.URL.Query()
	if !strings.Contains(string(page), `const PLAYER_ID = "`+q.Get("playerId")+`"`) {
		t.Fatalf("game page lacks player id:\n%s", page)
	}
	gameID := strings.Split(resp.Request.URL.Path, "/")[2]

	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	c, _, err := websocket.Dial(ctx, "ws"+strings.TrimPrefix(ts.URL, "http")+"/ws?gameId="+gameID+"&playerId="+q.Get("playerId"), nil)
	if err != nil {
		t.Fatal(err)
	}
	defer c.CloseNow()

	// Every round: just end the turn. The AI plays along until the game finishes.
	ended := -1
	for {
		_, data, err := c.Read(ctx)
		if err != nil {
			t.Fatal(err)
		}
		var env struct {
			Type string
			Data json.RawMessage
		}
		json.Unmarshal(data, &env)
		if env.Type != "STATE" {
			continue
		}
		var st StateDTO
		json.Unmarshal(env.Data, &st)
		if st.Phase == Finished {
			if st.TurnNo != maxTurns-1 && len(st.HandUnits) > 0 {
				t.Fatalf("finished early at turn %d", st.TurnNo)
			}
			return
		}
		if st.EnableEndTurn && st.TurnNo != ended {
			ended = st.TurnNo
			c.Write(ctx, websocket.MessageText, []byte(`{"type":"endturn"}`))
		}
	}
}

func TestMCPWithOAuth(t *testing.T) {
	s := newServer()
	ts := httptest.NewServer(s.routes("admin", "admin"))
	defer ts.Close()
	noRedirect := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}

	resp, _ := http.Post(ts.URL+"/mcp", "application/json", strings.NewReader(`{}`))
	if resp.StatusCode != 401 || !strings.Contains(resp.Header.Get("WWW-Authenticate"), "/.well-known/oauth-protected-resource") {
		t.Fatalf("want 401 with discovery header, got %s", resp.Status)
	}

	verifier := "a-long-random-verifier-string-for-pkce-1234567890"
	sum := sha256.Sum256([]byte(verifier))
	challenge := base64.RawURLEncoding.EncodeToString(sum[:])
	resp, _ = noRedirect.Get(ts.URL + "/oauth/authorize?response_type=code&redirect_uri=http://cb/x&state=st&code_challenge_method=S256&code_challenge=" + challenge)
	loc, _ := url.Parse(resp.Header.Get("Location"))
	if resp.StatusCode != 302 || loc.Query().Get("state") != "st" {
		t.Fatalf("authorize: %s %s", resp.Status, loc)
	}

	form := url.Values{"grant_type": {"authorization_code"}, "code": {loc.Query().Get("code")}, "code_verifier": {"wrong"}}
	if resp, _ = http.PostForm(ts.URL+"/oauth/token", form); resp.StatusCode != 400 {
		t.Fatal("bad PKCE verifier must fail")
	}
	resp, _ = noRedirect.Get(ts.URL + "/oauth/authorize?redirect_uri=http://cb/x&code_challenge_method=S256&code_challenge=" + challenge)
	loc, _ = url.Parse(resp.Header.Get("Location"))
	form.Set("code", loc.Query().Get("code"))
	form.Set("code_verifier", verifier)
	resp, _ = http.PostForm(ts.URL+"/oauth/token", form)
	var tok struct {
		AccessToken string `json:"access_token"`
	}
	json.NewDecoder(resp.Body).Decode(&tok)
	if tok.AccessToken == "" {
		t.Fatalf("no token: %s", resp.Status)
	}

	call := func(body string) map[string]any {
		req, _ := http.NewRequest("POST", ts.URL+"/mcp", strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+tok.AccessToken)
		resp, err := http.DefaultClient.Do(req)
		if err != nil || resp.StatusCode != 200 {
			t.Fatalf("mcp: %v %v", err, resp.Status)
		}
		var out map[string]any
		json.NewDecoder(resp.Body).Decode(&out)
		return out
	}
	out := call(`{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"create_game","arguments":{}}}`)
	text := out["result"].(map[string]any)["content"].([]any)[0].(map[string]any)["text"].(string)
	var created struct{ GameID, YourPlayerID string }
	json.Unmarshal([]byte(text), &created)
	if created.GameID == "" || s.game(created.GameID) == nil {
		t.Fatalf("create_game: %s", text)
	}
	out = call(`{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"deploy_unit","arguments":{"gameId":"` + created.GameID + `","playerId":"` + created.YourPlayerID + `","unitId":"x","x":0,"y":7}}}`)
	if out["result"].(map[string]any)["isError"] != true {
		t.Fatal("deploy before join must be an error")
	}
	if out = call(`{"jsonrpc":"2.0","id":3,"method":"nope"}`); out["error"] == nil {
		t.Fatal("unknown method must be a JSON-RPC error")
	}
}
