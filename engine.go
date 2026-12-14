package main

import (
	"encoding/json"
	"fmt"
	"log/slog"
	"slices"
	"sync"
	"time"
)

// stepDelay paces turn processing so browsers can animate each step.
var stepDelay = 180 * time.Millisecond

func impactDelay() time.Duration { return 2 * stepDelay }

type Server struct {
	mu    sync.Mutex
	games map[string]*Game
	hub   *Hub
	oauth *OAuth
}

func newServer() *Server {
	return &Server{games: map[string]*Game{}, hub: newHub(), oauth: newOAuth()}
}

func (s *Server) game(id string) *Game {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.games[id]
}

func (s *Server) allGames() []*Game {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]*Game, 0, len(s.games))
	for _, g := range s.games {
		out = append(out, g)
	}
	return out
}

func (s *Server) waitingGames() []*Game {
	var out []*Game
	for _, g := range s.allGames() {
		g.mu.Lock()
		if g.Phase == WaitingForPlayers {
			out = append(out, g)
		}
		g.mu.Unlock()
	}
	return out
}

func (s *Server) createGame(vsComputer bool) *Game {
	g := newGame()
	if vsComputer {
		g.addSecondPlayer(true)
	}
	s.mu.Lock()
	s.games[g.ID] = g
	s.mu.Unlock()
	if vsComputer {
		g.mu.Lock()
		s.playAI(g) // the AI takes its turn-0 deploy right away
		g.mu.Unlock()
	}
	return g
}

// joinGame adds player 1. Caller must not hold g.mu.
func (s *Server) joinGame(id string) (*Game, *Player, error) {
	g := s.game(id)
	if g == nil {
		return nil, nil, fmt.Errorf("no game with id '%s'", id)
	}
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.Phase != WaitingForPlayers {
		return nil, nil, fmt.Errorf("game already full")
	}
	p := g.addSecondPlayer(false)
	s.sendStateToAll(g)
	return g, p, nil
}

func (s *Server) removeGame(id string) {
	s.mu.Lock()
	delete(s.games, id)
	s.mu.Unlock()
}

// endTurn marks p done and starts processing once both players are done.
// Caller holds g.mu. Returns true if turn processing started.
func (s *Server) endTurn(g *Game, p *Player) bool {
	if g.Phase != Deploying || p == nil || p.Done {
		return false
	}
	p.Done = true
	s.sendStateToAll(g)
	if !g.bothDone() {
		return false
	}
	g.Phase = Processing
	s.sendStateToAll(g)
	go s.processTurn(g)
	return true
}

// playAI lets every computer player that still owes a turn take it. Caller holds g.mu.
func (s *Server) playAI(g *Game) {
	if g.Phase != Deploying {
		return
	}
	for _, p := range g.Players {
		if p == nil || !p.AI || p.Done {
			continue
		}
		for _, d := range decideDeployments(g, p) {
			handleSelect(g, p, d.UnitID)
			handleSelect(g, p, fmt.Sprintf("field_%d_%d", d.Field.X, d.Field.Y))
		}
		slog.Info("AI ended turn", "game", g.ID, "player", p.Index, "turn", g.TurnNo)
		s.endTurn(g, p)
	}
}

// processTurn runs in its own goroutine. It holds g.mu for each step and
// releases it while sleeping so players can still read state.
func (s *Server) processTurn(g *Game) {
	step := func(delay time.Duration, fn func() bool) bool {
		g.mu.Lock()
		changed := fn()
		g.mu.Unlock()
		if changed {
			time.Sleep(delay)
		}
		return changed
	}
	battle := func(resolve func(*Game) []BattleEvent) bool {
		var events []BattleEvent
		// Allow one windup and flight per volley, including simultaneous hits.
		// The next snapshot applies HP changes and removes defeated units.
		step(impactDelay(), func() bool {
			events = resolve(g)
			if len(events) > 0 {
				s.sendToAll(g, "BATTLE", events)
			}
			return len(events) > 0
		})
		if len(events) == 0 {
			return false
		}
		step(stepDelay, func() bool { removeDeadUnits(g); s.sendStateToAll(g); return true })
		return true
	}

	slog.Info("processing turn", "game", g.ID, "turn", g.TurnNo)
	step(stepDelay, func() bool { placeDeployedUnits(g); s.sendStateToAll(g); return true })
	for {
		moved := step(stepDelay, func() bool {
			if !moveAllUnits(g) {
				return false
			}
			s.sendStateToAll(g)
			return true
		})
		ranged := battle(resolveRangedBattles)
		melee := battle(resolveMeleeBattles)
		if !moved && !ranged && !melee {
			break
		}
	}

	g.mu.Lock()
	defer g.mu.Unlock()
	if p := soleCastleHolder(g); p != nil {
		p.Score += castleTurnBonus
	}
	if checkGameEnd(g) {
		g.Phase = Finished
		s.sendStateToAll(g)
		return
	}
	g.startNextTurn()
	s.sendStateToAll(g)
	s.playAI(g)
}

// --- Messages to browsers ------------------------------------------------------

func (s *Server) send(g *Game, p *Player, typ string, data any) {
	envelope := map[string]any{"type": typ, "data": data}
	if typ == "BATTLE" {
		envelope["impactMs"] = impactDelay().Milliseconds()
	}
	msg, err := json.Marshal(envelope)
	if err != nil {
		slog.Error("marshal", "err", err)
		return
	}
	s.hub.send(g.ID+"/"+p.ID, msg)
}

func (s *Server) sendToAll(g *Game, typ string, data any) {
	for _, p := range g.Players {
		if p != nil {
			s.send(g, p, typ, data)
		}
	}
}

func (s *Server) sendState(g *Game, p *Player) { s.send(g, p, "STATE", stateDTO(g, p)) }

func (s *Server) sendStateToAll(g *Game) {
	for _, p := range g.Players {
		if p != nil {
			s.sendState(g, p)
		}
	}
}

// --- Browser state DTO -----------------------------------------------------------

type FieldDTO struct {
	X          int        `json:"x"`
	Y          int        `json:"y"`
	Type       string     `json:"type"`
	Color      string     `json:"color"`
	Selectable bool       `json:"selectable"`
	Owner      int        `json:"owner"`
	Road       DeployType `json:"road,omitempty"`
}

type UnitDTO struct {
	ID                string `json:"id"`
	X                 int    `json:"x"`
	Y                 int    `json:"y"`
	Name              string `json:"name"`
	HP                int    `json:"hp"`
	MaxHP             int    `json:"maxHp"`
	Color             string `json:"color"`
	Selectable        bool   `json:"selectable"`
	Area              string `json:"area"`
	MeleeAtk          int    `json:"meleeAtk"`
	RangedAtk         int    `json:"rangedAtk"`
	Range             int    `json:"range"`
	DeployRestriction string `json:"deployRestriction"`
	Owner             int    `json:"owner"`
}

type StateDTO struct {
	GameID            string     `json:"gameId"`
	TurnNo            int        `json:"turnNo"`
	MaxTurns          int        `json:"maxTurns"`
	Phase             Phase      `json:"phase"`
	Fields            []FieldDTO `json:"fields"`
	Units             []UnitDTO  `json:"units"`
	HandUnits         []UnitDTO  `json:"handUnits"`
	EnableEndTurn     bool       `json:"enableEndTurn"`
	HelpText          string     `json:"helpText"`
	WinnerPlayerID    *string    `json:"winnerPlayerId"`
	SelectedUnitID    *string    `json:"selectedUnitId"`
	MyScore           int        `json:"myScore"`
	OpponentScore     int        `json:"opponentScore"`
	PlayerIndex       int        `json:"playerIndex"`
	VsComputer        bool       `json:"vsComputer"`
	OpponentConnected bool       `json:"opponentConnected"`
}

func nilIfEmpty(s string) *string {
	if s == "" {
		return nil
	}
	return &s
}

func rangeValue(t *UnitType) int {
	if t.Range == unlimitedRange {
		return -1
	}
	return t.Range
}

func fieldColor(f *Field) string {
	switch {
	case f.Type == Grass:
		return "#228B22"
	case f.Type == Castle:
		return "#000000"
	case f.Owner == 0:
		return "#CD5C5C"
	}
	return "#FF8C00"
}

func unitDTO(u *Unit, h Hex, color string, selectable bool, area string) UnitDTO {
	deploy := "Any deploy field"
	if u.Type.MainroadOnly {
		deploy = "Main road only (from round 2)"
	}
	return UnitDTO{u.ID, h.X, h.Y, u.Type.Name, u.HP, u.Type.MaxHP, color, selectable, area,
		u.Type.Melee, u.Type.Ranged, rangeValue(u.Type), deploy, u.Owner}
}

// stateDTO is the browser view of g for viewer. Caller holds g.mu.
func stateDTO(g *Game, viewer *Player) StateDTO {
	canAct := g.Phase == Deploying && !viewer.Done
	selected := viewer.Unit(viewer.SelectedUnitID)

	fields := make([]FieldDTO, 0, len(g.Board.fields))
	for _, f := range g.Board.fields {
		sel := canAct && selected != nil && f.Type == Deploy && deployError(g, viewer, selected, f) == ""
		fields = append(fields, FieldDTO{f.Pos.X, f.Pos.Y, string(f.Type), fieldColor(f), sel, f.Owner, f.DeployType})
	}

	units, hand := []UnitDTO{}, []UnitDTO{}
	for _, p := range g.Players {
		if p == nil {
			continue
		}
		color := "#DAA520"
		if p.Index == 1 {
			color = "#8B4513"
		}
		for _, u := range p.Units {
			switch {
			case u.Area == AreaBoard:
				units = append(units, unitDTO(u, u.Pos, color, false, "BOARD"))
			case u.Area == AreaHand && p == viewer && u.NextPoint != nil:
				hand = append(hand, unitDTO(u, Hex{}, color, false, "QUEUED"))
				units = append(units, unitDTO(u, *u.NextPoint, color, false, "QUEUED"))
			case u.Area == AreaHand && p == viewer:
				sel := canAct && len(validDeployFields(g, viewer, u)) > 0
				hand = append(hand, unitDTO(u, Hex{}, color, sel, "HAND"))
			}
		}
	}

	opp := g.Opponent(viewer.Index)
	oppScore := 0
	if opp != nil {
		oppScore = opp.Score
	}
	return StateDTO{g.ID, g.TurnNo, maxTurns, g.Phase, fields, units, hand, canAct,
		helpText(g, viewer), nilIfEmpty(g.WinnerID), nilIfEmpty(viewer.SelectedUnitID),
		viewer.Score, oppScore, viewer.Index, opp != nil && opp.AI, opp != nil && opp.Connected}
}

func helpText(g *Game, viewer *Player) string {
	round := fmt.Sprintf("Round %d of %d", g.TurnNo+1, maxTurns)
	switch {
	case g.Phase == WaitingForPlayers:
		return "Waiting for opponent to join..."
	case g.Phase == Finished:
		result := "You lose — your opponent held the castle at the end."
		if g.WinnerID == "" {
			result = "It's a tie — neither player held the castle outright."
		} else if g.WinnerID == viewer.ID {
			result = "You win — you held the castle at the end!"
		}
		oppScore := 0
		if opp := g.Opponent(viewer.Index); opp != nil {
			oppScore = opp.Score
		}
		return fmt.Sprintf("%s (Score: %d vs %d)", result, viewer.Score, oppScore)
	case g.Phase == Processing:
		return round + " — Processing..."
	case viewer.Done:
		return round + " — Waiting for opponent..."
	}
	return round + " — Deploy units, then end your turn."
}

// --- Computer opponent -------------------------------------------------------------

// Decision queues a hand unit onto a deploy field.
type Decision struct {
	UnitID string
	Field  Hex
}

// healthyAnchorHP: a Swordman on the castle with at least this HP needs no relief.
const healthyAnchorHP = 20

// decideDeployments is the AI's deploy policy. Winning means holding the castle
// at game end, so: keep a healthy Swordman on it via the main road, and use the
// dead-end road (which never reaches the castle) as a ranged camp.
func decideDeployments(g *Game, me *Player) []Decision {
	var out []Decision
	available := me.HandUnits()
	take := func(prefs ...*UnitType) *Unit {
		for _, t := range prefs {
			for i, u := range available {
				if u.Type == t {
					available = slices.Delete(available, i, i+1)
					return u
				}
			}
		}
		return nil
	}
	fieldOf := func(dt DeployType) *Field {
		for _, f := range g.Board.DeployFields(me.Index) {
			if f.DeployType == dt {
				return f
			}
		}
		return nil
	}

	if main := fieldOf(MainRoad); main != nil && g.TurnNo >= 1 {
		var pick *Unit
		if !hasHealthyAnchor(g, me) {
			pick = take(Swordman)
		}
		if pick == nil {
			pick = take(Archer, Wizard, Ram, Swordman)
		}
		if pick != nil {
			out = append(out, Decision{pick.ID, main.Pos})
		}
	}
	if dead := fieldOf(DeadEndRoad); dead != nil {
		if pick := take(Wizard, Ram, Archer); pick != nil {
			out = append(out, Decision{pick.ID, dead.Pos})
		}
	}
	return out
}

func hasHealthyAnchor(g *Game, me *Player) bool {
	for _, u := range me.BoardUnits() {
		if u.Type == Swordman && u.HP >= healthyAnchorHP && u.Pos == g.Board.castle.Pos {
			return true
		}
	}
	return false
}
