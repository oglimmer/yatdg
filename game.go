package main

import (
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"math"
	mrand "math/rand/v2"
	"sync"
)

type Area int

const (
	AreaHand Area = iota
	AreaBoard
	AreaGraveyard
)

type FieldType string

const (
	Grass  FieldType = "GRASS"
	Street FieldType = "STREET"
	Castle FieldType = "CASTLE"
	Deploy FieldType = "DEPLOY"
)

type DeployType string

const (
	MainRoad    DeployType = "MAINROAD"
	DeadEndRoad DeployType = "DEADENDROAD"
)

type Phase string

const (
	WaitingForPlayers Phase = "WAITING_FOR_PLAYERS"
	Deploying         Phase = "DEPLOYING"
	Processing        Phase = "PROCESSING"
	Finished          Phase = "FINISHED"
)

const (
	maxTurns        = 10
	castleBonus     = 100
	castleTurnBonus = 20
	unlimitedRange  = math.MaxInt
)

type UnitType struct {
	Name                        string
	MaxHP, Melee, Ranged, Range int
	MainroadOnly                bool
}

func (t *UnitType) IsRanged() bool { return t.Ranged > 0 }

var (
	Swordman  = &UnitType{"SWORDMAN", 40, 10, 0, 0, true}
	Archer    = &UnitType{"ARCHER", 20, 3, 15, 2, false}
	Wizard    = &UnitType{"WIZARD", 15, 0, 6, unlimitedRange, false}
	Ram       = &UnitType{"RAM", 5, 0, 25, 1, false}
	unitTypes = []*UnitType{Swordman, Archer, Wizard, Ram}
)

// Hex is an odd-row offset coordinate.
type Hex struct{ X, Y int }

func (h Hex) String() string { return fmt.Sprintf("(%d,%d)", h.X, h.Y) }

// Neighbors keeps the original order: movement takes the first valid one.
func (h Hex) Neighbors() []Hex {
	x, y := h.X, h.Y
	if y%2 != 0 {
		return []Hex{{x + 1, y - 1}, {x, y - 1}, {x - 1, y}, {x + 1, y}, {x + 1, y + 1}, {x, y + 1}}
	}
	return []Hex{{x, y - 1}, {x - 1, y - 1}, {x - 1, y}, {x + 1, y}, {x, y + 1}, {x - 1, y + 1}}
}

func (h Hex) cube() (int, int, int) {
	cx := h.X - (h.Y-(h.Y&1))/2
	cz := h.Y
	return cx, -cx - cz, cz
}

func (h Hex) Distance(o Hex) int {
	ax, ay, az := h.cube()
	bx, by, bz := o.cube()
	return (abs(ax-bx) + abs(ay-by) + abs(az-bz)) / 2
}

func abs(a int) int {
	if a < 0 {
		return -a
	}
	return a
}

type Field struct {
	Pos        Hex
	Type       FieldType
	Owner      int // 0/1 for STREET/DEPLOY, -1 otherwise
	DeployType DeployType
}

func (f *Field) TraversableBy(player int) bool {
	switch f.Type {
	case Street:
		return f.Owner == player || f.Owner == -1
	case Castle:
		return true
	case Deploy:
		return f.Owner == player
	}
	return false
}

type Board struct {
	fields []*Field // insertion order matters for deploy field order
	byPos  map[Hex]*Field
	castle *Field
}

func (b *Board) add(f *Field) {
	b.fields = append(b.fields, f)
	b.byPos[f.Pos] = f
	if f.Type == Castle {
		b.castle = f
	}
}

func (b *Board) Field(h Hex) *Field { return b.byPos[h] }

func (b *Board) Neighbors(h Hex) []*Field {
	var out []*Field
	for _, n := range h.Neighbors() {
		if f := b.byPos[n]; f != nil {
			out = append(out, f)
		}
	}
	return out
}

func (b *Board) DeployFields(player int) []*Field {
	var out []*Field
	for _, f := range b.fields {
		if f.Type == Deploy && f.Owner == player {
			out = append(out, f)
		}
	}
	return out
}

// newBoard builds the 19x9 board with 3 roads, matching the original DefaultMap.
func newBoard() *Board {
	b := &Board{byPos: map[Hex]*Field{}}
	b.add(&Field{Hex{0, 4}, Deploy, 0, MainRoad})
	b.add(&Field{Hex{18, 4}, Deploy, 1, MainRoad})
	b.add(&Field{Hex{0, 7}, Deploy, 0, DeadEndRoad})
	b.add(&Field{Hex{18, 1}, Deploy, 1, DeadEndRoad})
	b.add(&Field{Hex{9, 4}, Castle, -1, ""})
	street := func(x, y, owner int) { b.add(&Field{Hex{x, y}, Street, owner, ""}) }
	for x := 1; x <= 8; x++ {
		street(x, 4, 0)
	}
	for x := 10; x <= 17; x++ {
		street(x, 4, 1)
	}
	// Road B: player 0's dead-end road + bridge up to main road
	for x := 1; x <= 15; x++ {
		street(x, 7, 0)
	}
	street(16, 6, 0)
	street(16, 5, 0)
	// Road A: player 1's dead-end road + bridge down to main road
	for x := 3; x <= 17; x++ {
		street(x, 1, 1)
	}
	street(3, 2, 1)
	street(2, 3, 1)
	for y := 0; y < 9; y++ {
		for x := 0; x < 19; x++ {
			if b.byPos[Hex{x, y}] == nil {
				b.add(&Field{Hex{x, y}, Grass, -1, ""})
			}
		}
	}
	return b
}

type Unit struct {
	ID        string
	Type      *UnitType
	Owner     int
	HP        int
	Pos       Hex
	Area      Area
	NextPoint *Hex // queued deploy target, consumed by the turn processor
	History   []Hex
}

func newUnit(t *UnitType, owner int) *Unit {
	return &Unit{ID: randomID(), Type: t, Owner: owner, HP: t.MaxHP}
}

func (u *Unit) Dead() bool { return u.HP <= 0 }

func (u *Unit) damage(d int) { u.HP = max(0, u.HP-d) }

func (u *Unit) moveTo(h Hex) {
	u.History = append(u.History, u.Pos)
	u.Pos = h
}

type Player struct {
	ID             string
	Index          int
	Units          []*Unit
	SelectedUnitID string
	Done           bool
	Score          int
	Connected      bool
	AI             bool
}

func newPlayer(index int) *Player {
	p := &Player{ID: randomID(), Index: index}
	for _, t := range []*UnitType{Swordman, Swordman, Archer, Wizard, Ram} {
		p.Units = append(p.Units, newUnit(t, index))
	}
	return p
}

func (p *Player) inArea(a Area) []*Unit {
	var out []*Unit
	for _, u := range p.Units {
		if u.Area == a {
			out = append(out, u)
		}
	}
	return out
}

func (p *Player) HandUnits() []*Unit  { return p.inArea(AreaHand) }
func (p *Player) BoardUnits() []*Unit { return p.inArea(AreaBoard) }

func (p *Player) Unit(id string) *Unit {
	for _, u := range p.Units {
		if u.ID == id {
			return u
		}
	}
	return nil
}

// queuedAt reports whether one of p's units is already queued to deploy at h.
func (p *Player) queuedAt(h Hex) bool {
	for _, u := range p.Units {
		if u.NextPoint != nil && *u.NextPoint == h {
			return true
		}
	}
	return false
}

// Game state. mu guards every field of the game and of its players and units.
type Game struct {
	mu       sync.Mutex
	ID       string
	Players  [2]*Player
	Board    *Board
	TurnNo   int
	Phase    Phase
	WinnerID string // "" = tie or ongoing
}

func newGame() *Game {
	g := &Game{ID: randomID(), Board: newBoard(), Phase: WaitingForPlayers}
	g.Players[0] = newPlayer(0)
	return g
}

func (g *Game) addSecondPlayer(ai bool) *Player {
	p := newPlayer(1)
	p.AI, p.Connected = ai, ai
	g.Players[1] = p
	g.Phase = Deploying
	return p
}

func (g *Game) PlayerByID(id string) *Player {
	for _, p := range g.Players {
		if p != nil && p.ID == id {
			return p
		}
	}
	return nil
}

func (g *Game) Opponent(index int) *Player { return g.Players[1-index] }

func (g *Game) bothDone() bool {
	return g.Players[0] != nil && g.Players[1] != nil && g.Players[0].Done && g.Players[1].Done
}

func randomID() string {
	b := make([]byte, 8)
	rand.Read(b)
	return hex.EncodeToString(b)
}

// --- Deployment ---------------------------------------------------------------

// deployError returns why unit may not deploy onto f, or "" if it may.
func deployError(g *Game, p *Player, u *Unit, f *Field) string {
	switch {
	case f == nil || f.Type != Deploy:
		return "not a deploy field"
	case f.Owner != p.Index:
		return fmt.Sprintf("deploy field %v does not belong to you", f.Pos)
	case u.Type.MainroadOnly && f.DeployType != MainRoad:
		return u.Type.Name + " can only be deployed on a MAINROAD deploy field"
	case f.DeployType == MainRoad && g.TurnNo < 1:
		return "the MAINROAD deploy field is only available from round 2 onwards"
	case p.queuedAt(f.Pos):
		return fmt.Sprintf("another unit is already queued to deploy at %v", f.Pos)
	}
	return ""
}

func validDeployFields(g *Game, p *Player, u *Unit) []*Field {
	var out []*Field
	for _, f := range g.Board.DeployFields(p.Index) {
		if deployError(g, p, u, f) == "" {
			out = append(out, f)
		}
	}
	return out
}

// handleSelect is the UI's two-click flow: click a hand unit, then a deploy field.
func handleSelect(g *Game, p *Player, uiElementID string) {
	var x, y int
	if _, err := fmt.Sscanf(uiElementID, "field_%d_%d", &x, &y); err != nil {
		if uiElementID == p.SelectedUnitID {
			p.SelectedUnitID = ""
		} else if u := p.Unit(uiElementID); u != nil && u.Area == AreaHand {
			p.SelectedUnitID = uiElementID
		}
		return
	}
	u := p.Unit(p.SelectedUnitID)
	if u == nil || u.Area != AreaHand {
		return
	}
	f := g.Board.Field(Hex{x, y})
	if deployError(g, p, u, f) != "" {
		return
	}
	u.NextPoint = &f.Pos
	p.SelectedUnitID = ""
}

// deployUnit is the single-call deploy used by MCP; it explains rejections.
func deployUnit(g *Game, p *Player, unitID string, h Hex) error {
	u := p.Unit(unitID)
	switch {
	case u == nil:
		return fmt.Errorf("no unit with id '%s' belongs to you", unitID)
	case u.Area != AreaHand:
		return fmt.Errorf("unit '%s' is not in your hand", unitID)
	case u.NextPoint != nil:
		return fmt.Errorf("unit '%s' is already queued to deploy at %v; clear it first", unitID, *u.NextPoint)
	}
	f := g.Board.Field(h)
	if f == nil || f.Type != Deploy {
		return fmt.Errorf("no deploy field at %v", h)
	}
	if msg := deployError(g, p, u, f); msg != "" {
		return fmt.Errorf("%s", msg)
	}
	u.NextPoint = &f.Pos
	p.SelectedUnitID = ""
	return nil
}

func clearDeployment(p *Player, unitID string) error {
	u := p.Unit(unitID)
	if u == nil {
		return fmt.Errorf("no unit with id '%s' belongs to you", unitID)
	}
	if u.NextPoint == nil {
		return fmt.Errorf("unit '%s' has no queued deployment to clear", unitID)
	}
	u.NextPoint = nil
	return nil
}

// --- Movement -----------------------------------------------------------------

func occupiedByFriendly(g *Game, h Hex, player int) bool {
	for _, u := range g.Players[player].BoardUnits() {
		if u.Pos == h {
			return true
		}
	}
	return false
}

func moveAllUnits(g *Game) bool {
	moved := false
	for _, p := range g.Players {
		for _, u := range p.BoardUnits() {
			if moveUnit(g, u) {
				moved = true
			}
		}
	}
	return moved
}

func moveUnit(g *Game, u *Unit) bool {
	for _, n := range g.Board.Neighbors(u.Pos) {
		if !n.TraversableBy(u.Owner) || n.Pos == u.Pos || occupiedByFriendly(g, n.Pos, u.Owner) {
			continue
		}
		if visited(u, n.Pos) {
			continue
		}
		u.moveTo(n.Pos)
		return true
	}
	return false
}

func visited(u *Unit, h Hex) bool {
	for _, v := range u.History {
		if v == h {
			return true
		}
	}
	return false
}

func placeDeployedUnits(g *Game) {
	for _, p := range g.Players {
		for _, u := range p.Units {
			if u.NextPoint == nil || u.Area != AreaHand {
				continue
			}
			u.Pos, u.Area, u.NextPoint = *u.NextPoint, AreaBoard, nil
			// A friendly unit still on the deploy field gets pushed off it.
			for _, o := range p.BoardUnits() {
				if o != u && o.Pos == u.Pos {
					pushBackward(g, o)
					break
				}
			}
		}
	}
}

func pushBackward(g *Game, u *Unit) {
	for _, n := range g.Board.Neighbors(u.Pos) {
		if n.TraversableBy(u.Owner) && !occupiedByFriendly(g, n.Pos, u.Owner) {
			u.Pos = n.Pos
			return
		}
	}
}

// --- Battle -------------------------------------------------------------------

type BattleEvent struct {
	AttackerID string `json:"attackerId"`
	TargetID   string `json:"targetId"`
	Damage     int    `json:"damage"`
	Type       string `json:"type"`
}

// roll returns a random int in [0, atk).
func roll(atk int) int {
	if atk <= 0 {
		return 0
	}
	return mrand.IntN(atk)
}

func resolveRangedBattles(g *Game) []BattleEvent {
	var events []BattleEvent
	for _, p := range g.Players {
		opp := g.Opponent(p.Index)
		for _, u := range p.BoardUnits() {
			if !u.Type.IsRanged() || u.Dead() {
				continue
			}
			var targets []*Unit
			for _, e := range opp.BoardUnits() {
				if !e.Dead() && (u.Type.Range == unlimitedRange || u.Pos.Distance(e.Pos) <= u.Type.Range) {
					targets = append(targets, e)
				}
			}
			if len(targets) == 0 {
				continue
			}
			t := targets[mrand.IntN(len(targets))]
			if d := roll(u.Type.Ranged); d > 0 {
				t.damage(d)
				events = append(events, BattleEvent{u.ID, t.ID, d, "RANGED"})
			}
		}
	}
	return events
}

func resolveMeleeBattles(g *Game) []BattleEvent {
	var events []BattleEvent
	p1Units := g.Players[1].BoardUnits()
	for _, u0 := range g.Players[0].BoardUnits() {
		if u0.Dead() {
			continue
		}
		for _, u1 := range p1Units {
			if u1.Dead() || u0.Pos != u1.Pos {
				continue
			}
			// simultaneous: both roll before either takes damage
			d0, d1 := roll(u0.Type.Melee), roll(u1.Type.Melee)
			if d0 > 0 {
				u1.damage(d0)
				events = append(events, BattleEvent{u0.ID, u1.ID, d0, "MELEE"})
			}
			if d1 > 0 {
				u0.damage(d1)
				events = append(events, BattleEvent{u1.ID, u0.ID, d1, "MELEE"})
			}
		}
	}
	return events
}

func removeDeadUnits(g *Game) {
	for _, p := range g.Players {
		for _, u := range p.Units {
			if u.Area == AreaBoard && u.Dead() {
				u.Area = AreaGraveyard
				g.Opponent(p.Index).Score += u.Type.MaxHP
			}
		}
	}
}

// --- End of turn ----------------------------------------------------------------

// soleCastleHolder returns the only player on the castle, or nil if empty or contested.
func soleCastleHolder(g *Game) *Player {
	var holder *Player
	for _, p := range g.Players {
		for _, u := range p.BoardUnits() {
			if u.Pos == g.Board.castle.Pos {
				if holder != nil && holder != p {
					return nil
				}
				holder = p
			}
		}
	}
	return holder
}

// checkGameEnd sets the winner and returns true when the game is over.
// turnNo is 0-based, so the last turn is maxTurns-1 (no extra round).
func checkGameEnd(g *Game) bool {
	noUnitsLeft := true
	for _, p := range g.Players {
		if len(p.HandUnits()) > 0 || len(p.BoardUnits()) > 0 {
			noUnitsLeft = false
		}
	}
	if g.TurnNo < maxTurns-1 && !noUnitsLeft {
		return false
	}
	if w := soleCastleHolder(g); w != nil {
		w.Score += castleBonus
		g.WinnerID = w.ID
	}
	return true
}

// grantRandomUnit gives the player with fewer board units a random new unit.
func grantRandomUnit(g *Game) {
	p0, p1 := g.Players[0], g.Players[1]
	b0, b1 := len(p0.BoardUnits()), len(p1.BoardUnits())
	grant := func(p *Player) {
		p.Units = append(p.Units, newUnit(unitTypes[mrand.IntN(len(unitTypes))], p.Index))
	}
	switch {
	case b0 == 0 && b1 == 0:
		grant(p0)
		grant(p1)
	case b0 < b1:
		grant(p0)
	case b1 < b0:
		grant(p1)
	}
}

func (g *Game) startNextTurn() {
	grantRandomUnit(g)
	g.TurnNo++
	for _, p := range g.Players {
		p.Done, p.SelectedUnitID = false, ""
	}
	g.Phase = Deploying
}
