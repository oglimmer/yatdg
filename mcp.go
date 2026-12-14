package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"strings"
)

// MCP endpoint: JSON-RPC 2.0 over the Streamable HTTP transport (request/response
// subset only; no server-initiated GET stream). Requires a Bearer token from OAuth.

const mcpInstructions = `YATDG is a two-player turn-based hex strategy game. Deploy fantasy units that march along roads toward the central castle; hold the castle to win.

Typical flow:
  1. create_game  -> returns gameId and your playerId (player 0).
  2. join_game    -> a second player (possibly you, to play both sides) takes player 1.
  3. get_state    -> inspect the board, your hand, and each unit's validDeployTargets.
  4. deploy_unit  -> queue units onto deploy fields (repeat as desired).
  5. end_turn     -> when both players end, movement and battles resolve automatically.
  6. Poll get_state until the phase returns to DEPLOYING (next round) or FINISHED.`

type rpcRequest struct {
	ID     json.RawMessage `json:"id"`
	Method string          `json:"method"`
	Params json.RawMessage `json:"params"`
}

func (s *Server) mcpUnauthorized(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("WWW-Authenticate", `Bearer resource_metadata="`+baseURL(r)+`/.well-known/oauth-protected-resource"`)
	writeJSON(w, http.StatusUnauthorized, map[string]string{
		"error": "invalid_token", "error_description": "A valid Bearer access token is required"})
}

func (s *Server) handleMCPGet(w http.ResponseWriter, r *http.Request) {
	if !s.oauth.validAccessToken(r.Header.Get("Authorization")) {
		s.mcpUnauthorized(w, r)
		return
	}
	w.WriteHeader(http.StatusMethodNotAllowed)
}

func (s *Server) handleMCP(w http.ResponseWriter, r *http.Request) {
	if !s.oauth.validAccessToken(r.Header.Get("Authorization")) {
		s.mcpUnauthorized(w, r)
		return
	}
	var body json.RawMessage
	if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
		http.Error(w, "invalid JSON", http.StatusBadRequest)
		return
	}
	isBatch := len(bytes.TrimSpace(body)) > 0 && bytes.TrimSpace(body)[0] == '['
	var reqs []json.RawMessage
	if isBatch {
		json.Unmarshal(body, &reqs)
	} else {
		reqs = []json.RawMessage{body}
	}
	var responses []any
	for _, raw := range reqs {
		if resp := s.handleRPC(raw); resp != nil {
			responses = append(responses, resp)
		}
	}
	if len(responses) == 0 {
		w.WriteHeader(http.StatusAccepted) // notifications only
		return
	}
	// Claude's transport expects replies framed as Server-Sent Events when it accepts them.
	if strings.Contains(strings.ToLower(r.Header.Get("Accept")), "text/event-stream") {
		w.Header().Set("Content-Type", "text/event-stream")
		for _, resp := range responses {
			b, _ := json.Marshal(resp)
			fmt.Fprintf(w, "event: message\ndata: %s\n\n", b)
		}
		return
	}
	if isBatch {
		writeJSON(w, http.StatusOK, responses)
	} else {
		writeJSON(w, http.StatusOK, responses[0])
	}
}

// handleRPC answers one JSON-RPC message; nil means no reply (notification).
func (s *Server) handleRPC(raw json.RawMessage) any {
	var req rpcRequest
	if json.Unmarshal(raw, &req) != nil || req.Method == "" {
		return rpcError(req.ID, -32600, "Invalid Request")
	}
	isNotification := len(req.ID) == 0 || string(req.ID) == "null"
	if isNotification || strings.HasPrefix(req.Method, "notifications/") {
		return nil
	}
	var result any
	switch req.Method {
	case "initialize":
		var p struct {
			ProtocolVersion string `json:"protocolVersion"`
		}
		json.Unmarshal(req.Params, &p)
		if p.ProtocolVersion == "" {
			p.ProtocolVersion = "2025-06-18"
		}
		result = map[string]any{
			"protocolVersion": p.ProtocolVersion,
			"capabilities":    map[string]any{"tools": map[string]bool{"listChanged": false}},
			"serverInfo":      map[string]string{"name": "yatdg-mcp", "version": "1.0.0"},
			"instructions":    mcpInstructions,
		}
	case "ping":
		result = map[string]any{}
	case "tools/list":
		result = map[string]any{"tools": mcpTools}
	case "tools/call":
		result = s.callTool(req.Params)
	case "resources/list":
		result = map[string]any{"resources": []any{}}
	case "resources/templates/list":
		result = map[string]any{"resourceTemplates": []any{}}
	case "prompts/list":
		result = map[string]any{"prompts": []any{}}
	default:
		return rpcError(req.ID, -32601, "Method not found: "+req.Method)
	}
	return map[string]any{"jsonrpc": "2.0", "id": req.ID, "result": result}
}

func rpcError(id json.RawMessage, code int, msg string) any {
	if len(id) == 0 {
		id = json.RawMessage("null")
	}
	return map[string]any{"jsonrpc": "2.0", "id": id, "error": map[string]any{"code": code, "message": msg}}
}

// --- Tools ------------------------------------------------------------------------

func tool(name, desc string, required []string, props ...[3]string) map[string]any {
	properties := map[string]any{}
	for _, p := range props {
		properties[p[0]] = map[string]string{"type": p[1], "description": p[2]}
	}
	if required == nil {
		required = []string{}
	}
	return map[string]any{"name": name, "description": desc,
		"inputSchema": map[string]any{"type": "object", "properties": properties, "required": required}}
}

var (
	pGameID   = [3]string{"gameId", "string", "The id of the game"}
	pPlayerID = [3]string{"playerId", "string", "Your playerId"}
	mcpTools  = []map[string]any{
		tool("create_game", "Create a new game. You become player 0. Returns the gameId and your playerId. The game waits until a second player joins (via join_game).", nil),
		tool("join_game", "Join an existing game as player 1. Starts the deploying phase. Returns your playerId.",
			[]string{"gameId"}, [3]string{"gameId", "string", "The id of the game to join"}),
		tool("list_games", "List games that are waiting for a second player to join.", nil),
		tool("get_state", "Get the full game state. Provide your playerId to also see your hand, the legal deploy targets for each of your units, and whose-turn information.",
			[]string{"gameId"}, pGameID, [3]string{"playerId", "string", "Your playerId (optional; gives a player-specific view)"}),
		tool("deploy_unit", "Queue one of your hand units to be deployed at a deploy-field coordinate. The unit is placed on the board when the turn is processed. Use get_state to see each unit's validDeployTargets first.",
			[]string{"gameId", "playerId", "unitId", "x", "y"}, pGameID, pPlayerID,
			[3]string{"unitId", "string", "The id of the hand unit to deploy"},
			[3]string{"x", "integer", "X coordinate of the deploy field"},
			[3]string{"y", "integer", "Y coordinate of the deploy field"}),
		tool("clear_deployment", "Cancel a queued (not yet processed) deployment for one of your units, returning it to your hand.",
			[]string{"gameId", "playerId", "unitId"}, pGameID, pPlayerID,
			[3]string{"unitId", "string", "The id of the unit whose queued deployment to clear"}),
		tool("end_turn", "End your turn for this round. When both players have ended, the turn is processed (units move and battles resolve) and a new round begins, or the game finishes.",
			[]string{"gameId", "playerId"}, pGameID, pPlayerID),
	}
)

type toolArgs map[string]any

func (a toolArgs) str(k string) (string, error) {
	switch v := a[k].(type) {
	case string:
		if strings.TrimSpace(v) != "" {
			return v, nil
		}
	case float64:
		return strconv.FormatFloat(v, 'f', -1, 64), nil
	}
	return "", fmt.Errorf("missing required parameter: %s", k)
}

func (a toolArgs) int(k string) (int, error) {
	switch v := a[k].(type) {
	case float64:
		return int(v), nil
	case string:
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil {
			return n, nil
		}
	}
	return 0, fmt.Errorf("missing or invalid integer parameter: %s", k)
}

func (s *Server) callTool(params json.RawMessage) any {
	var p struct {
		Name      string   `json:"name"`
		Arguments toolArgs `json:"arguments"`
	}
	json.Unmarshal(params, &p)
	result, err := s.runTool(p.Name, p.Arguments)
	text, isErr := "", err != nil
	if isErr {
		text = "Error: " + err.Error()
	} else {
		b, _ := json.MarshalIndent(result, "", "  ")
		text = string(b)
	}
	return map[string]any{"content": []any{map[string]string{"type": "text", "text": text}}, "isError": isErr}
}

func (s *Server) runTool(name string, a toolArgs) (any, error) {
	switch name {
	case "create_game":
		g := s.createGame(false)
		g.mu.Lock()
		defer g.mu.Unlock()
		return map[string]any{
			"message":         "Game created. You are player 0. Waiting for a second player to join.",
			"gameId":          g.ID,
			"yourPlayerId":    g.Players[0].ID,
			"yourPlayerIndex": 0,
			"note":            "Share gameId so an opponent can join_game, or call join_game yourself to control player 1 and play both sides.",
			"state":           mcpState(g, g.Players[0]),
		}, nil
	case "list_games":
		games := []any{}
		for _, g := range s.waitingGames() {
			games = append(games, map[string]any{"gameId": g.ID, "phase": WaitingForPlayers})
		}
		return map[string]any{"waitingGames": games, "count": len(games)}, nil
	case "join_game":
		id, err := a.str("gameId")
		if err != nil {
			return nil, err
		}
		g, p, err := s.joinGame(id)
		if err != nil {
			return nil, err
		}
		g.mu.Lock()
		defer g.mu.Unlock()
		return map[string]any{
			"message":         "Joined game as player 1. The deploying phase has begun.",
			"gameId":          g.ID,
			"yourPlayerId":    p.ID,
			"yourPlayerIndex": 1,
			"state":           mcpState(g, p),
		}, nil
	}

	// The remaining tools act on an existing game.
	gameID, err := a.str("gameId")
	if err != nil {
		return nil, err
	}
	g := s.game(gameID)
	if g == nil {
		return nil, fmt.Errorf("no game with id '%s'", gameID)
	}
	g.mu.Lock()
	defer g.mu.Unlock()

	if name == "get_state" {
		pid, _ := a.str("playerId")
		if pid == "" {
			return mcpState(g, nil), nil
		}
		p := g.PlayerByID(pid)
		if p == nil {
			return nil, fmt.Errorf("no player with id '%s' in game %s", pid, g.ID)
		}
		return mcpState(g, p), nil
	}

	pid, err := a.str("playerId")
	if err != nil {
		return nil, err
	}
	p := g.PlayerByID(pid)
	if p == nil {
		return nil, fmt.Errorf("no player with id '%s' in game %s", pid, g.ID)
	}
	if g.Phase != Deploying {
		return nil, fmt.Errorf("cannot act now: game phase is %s (only allowed during DEPLOYING)", g.Phase)
	}

	switch name {
	case "deploy_unit":
		if p.Done {
			return nil, errors.New("you have already ended your turn; you cannot deploy more units")
		}
		unitID, err := a.str("unitId")
		if err != nil {
			return nil, err
		}
		x, err := a.int("x")
		if err != nil {
			return nil, err
		}
		y, err := a.int("y")
		if err != nil {
			return nil, err
		}
		if err := deployUnit(g, p, unitID, Hex{x, y}); err != nil {
			return nil, err
		}
		s.sendState(g, p)
		return map[string]any{
			"message": fmt.Sprintf("Unit '%s' queued to deploy at (%d,%d). It is placed on the board when the turn is processed. Call end_turn when finished deploying.", unitID, x, y),
			"state":   mcpState(g, p),
		}, nil
	case "clear_deployment":
		unitID, err := a.str("unitId")
		if err != nil {
			return nil, err
		}
		if err := clearDeployment(p, unitID); err != nil {
			return nil, err
		}
		s.sendState(g, p)
		return map[string]any{
			"message": "Cleared the queued deployment for unit '" + unitID + "'.",
			"state":   mcpState(g, p),
		}, nil
	case "end_turn":
		if p.Done {
			return nil, errors.New("you have already ended your turn this round")
		}
		processing := s.endTurn(g, p)
		msg := "You have ended your turn. Waiting for your opponent to end theirs."
		if processing {
			msg = "Both players have ended their turn. The turn is being processed (movement and battles); poll get_state until the phase returns to DEPLOYING or becomes FINISHED."
		}
		return map[string]any{"message": msg, "processing": processing, "state": mcpState(g, p)}, nil
	}
	return nil, fmt.Errorf("unknown tool: %s", name)
}

// --- State for LLM clients -------------------------------------------------------------

func coord(h Hex) map[string]any { return map[string]any{"x": h.X, "y": h.Y} }

func unitStats(u *Unit) map[string]any {
	rangeNote := fmt.Sprintf("%d hex(es)", u.Type.Range)
	if u.Type.Range == unlimitedRange {
		rangeNote = "unlimited"
	}
	deploy := "any of your deploy fields"
	if u.Type.MainroadOnly {
		deploy = "MAINROAD deploy field only (from round 2)"
	}
	return map[string]any{
		"id": u.ID, "type": u.Type.Name, "hp": u.HP, "maxHp": u.Type.MaxHP,
		"meleeAttack": u.Type.Melee, "rangedAttack": u.Type.Ranged,
		"range": rangeValue(u.Type), "rangeNote": rangeNote, "deployRestriction": deploy,
	}
}

// mcpState describes g for an LLM; viewer may be nil. Caller holds g.mu.
func mcpState(g *Game, viewer *Player) map[string]any {
	s := map[string]any{
		"gameId":    g.ID,
		"phase":     g.Phase,
		"turnNo":    g.TurnNo,
		"round":     g.TurnNo + 1,
		"maxRounds": maxTurns,
		"finished":  g.Phase == Finished,
		"castle":    coord(g.Board.castle.Pos),
	}
	if g.Phase == Finished {
		s["winnerPlayerId"] = nilIfEmpty(g.WinnerID)
		s["outcome"] = outcomeText(g, viewer)
	}

	players, boardUnits := []any{}, []any{}
	for _, p := range g.Players {
		if p == nil {
			continue
		}
		color := "yellow"
		if p.Index == 1 {
			color = "brown"
		}
		players = append(players, map[string]any{
			"playerId": p.ID, "index": p.Index, "color": color, "score": p.Score, "done": p.Done,
			"connected": p.Connected, "handUnitCount": len(p.HandUnits()), "boardUnitCount": len(p.BoardUnits()),
		})
		for _, u := range p.BoardUnits() {
			m := unitStats(u)
			m["position"] = coord(u.Pos)
			m["ownerIndex"] = u.Owner
			if viewer != nil {
				m["owner"] = "opponent"
				if u.Owner == viewer.Index {
					m["owner"] = "you"
				}
			}
			boardUnits = append(boardUnits, m)
		}
	}
	s["players"], s["boardUnits"] = players, boardUnits

	if viewer != nil {
		hand := []any{}
		for _, u := range viewer.HandUnits() {
			m := unitStats(u)
			m["queuedDeployAt"], m["validDeployTargets"] = nil, []any{}
			if u.NextPoint != nil {
				m["queuedDeployAt"] = coord(*u.NextPoint)
			} else {
				targets := []any{}
				for _, f := range validDeployFields(g, viewer, u) {
					c := coord(f.Pos)
					c["deployType"] = f.DeployType
					targets = append(targets, c)
				}
				m["validDeployTargets"] = targets
			}
			hand = append(hand, m)
		}
		fields := []any{}
		for _, f := range g.Board.DeployFields(viewer.Index) {
			c := coord(f.Pos)
			c["deployType"] = f.DeployType
			c["availableThisTurn"] = !(f.DeployType == MainRoad && g.TurnNo < 1)
			c["occupiedByQueuedUnit"] = viewer.queuedAt(f.Pos)
			fields = append(fields, c)
		}
		canAct := g.Phase == Deploying && !viewer.Done
		s["you"] = map[string]any{
			"playerId": viewer.ID, "index": viewer.Index, "score": viewer.Score, "done": viewer.Done,
			"hand": hand, "deployFields": fields, "canDeploy": canAct, "canEndTurn": canAct,
		}
	}
	s["help"] = mcpHelp(g, viewer)
	return s
}

func mcpHelp(g *Game, viewer *Player) string {
	switch {
	case g.Phase == WaitingForPlayers:
		return "Waiting for a second player. Call join_game to fill the seat."
	case g.Phase == Processing:
		return "The turn is being processed (movement and battles). Poll get_state until the phase returns to DEPLOYING or becomes FINISHED."
	case g.Phase == Finished:
		return "The game is over. " + outcomeText(g, viewer)
	case viewer != nil && viewer.Done:
		return "You have ended your turn. Waiting for your opponent."
	}
	return fmt.Sprintf("Deploy units from your hand onto valid deploy fields, then call end_turn. Units advance one field along your road each step toward the castle at %v.", g.Board.castle.Pos)
}

func outcomeText(g *Game, viewer *Player) string {
	switch {
	case g.WinnerID == "":
		return "It's a tie — no unit held the castle."
	case viewer != nil && g.WinnerID == viewer.ID:
		return "You win!"
	case viewer != nil:
		return "You lose."
	}
	return fmt.Sprintf("Winner: player %d", g.PlayerByID(g.WinnerID).Index)
}
