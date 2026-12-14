# Game Logic

YATDG is a two-player turn-based tactical strategy game played on a hexagonal grid. Players deploy fantasy units and advance them along roads toward a central castle. The player who holds the castle alone after 10 rounds wins.

## Board Layout

The board is a 19x9 hexagonal grid (`newBoard` in `game.go`) with three roads connecting the two sides:

- **Main Road** (y=4): Runs horizontally across the center. Player 0 deploys at (0,4), Player 1 at (18,4). The castle sits at (9,4).
- **Road A** (y=1): A side road ending at (3,2)→(2,3), beside the opposing main road. Player 1's dead-end deploy field is at (18,1).
- **Road B** (y=7): A side road ending at (16,6)→(16,5), beside the opposing main road. Player 0's dead-end deploy field is at (0,7).

Field types: GRAS (grass, non-traversable filler), STREET (player-specific roads), CASTLE (the objective, black), DEPLOY (deployment zones).

Each player has two deploy fields:
- **MAINROAD** deploy field — on the main road. Only available starting from turn 1.
- **DEADENDROAD** deploy field — on the side road. Available from turn 0.

## Units

Each player gets 5 units, all starting in the HAND area:

| Unit | Count | Life | Melee Atk | Ranged Atk | Range | Deploy Restriction |
|------|-------|------|-----------|------------|-------|--------------------|
| Swordman | 2 | 40 | 10 | — | — | MAINROAD only |
| Archer | 1 | 20 | 3 | 15 | 2 fields | Any deploy field |
| Wizard | 1 | 15 | 0 | 6 | Unlimited | Any deploy field |
| Ram | 1 | 5 | 0 | 25 | 1 field | Any deploy field |

In the browser, your flags and health bars are blue and the opponent’s are red. The map rotates so your army starts on the left in landscape or the bottom in portrait.

## Deployment

Deployment uses a two-click mechanism:

1. Player clicks a unit in their hand to select it. The valid deploy fields for that unit light up.
2. Player clicks a deploy field to place the unit there.

Swordmen can only be placed on the MAINROAD deploy field (available from turn 1). Ranged units can be placed on either deploy field. Only one unit can be deployed per available field per turn. Clicking the selected unit again deselects it. Click a queued card to undo before ending the turn.

The unit doesn't actually move to the board until the turn is processed — its `nextPoint` is set, and the turn processor places it at the start of execution.

## Turn Flow

1. Both players deploy units and/or press "End Turn."
2. When both players are done, `processTurn` runs in the background:
   1. **Place deployed units** on the board.
   2. **Movement/battle loop** (repeats until no units move and no battles occur):
      - Movement phase: each unit advances one field forward along its road.
      - Ranged battle phase.
      - Melee battle phase.
   3. **New turn** begins unless the game has ended. The player with fewer units on the board gets one random reinforcement. Both players get one if the board is empty.

## Movement

Units move automatically along their player's road toward the castle, one field per step within each loop iteration of the turn processor.

- A unit moves to an adjacent road field that belongs to (or is accessible by) its player.
- A unit will **not** revisit a field in its point history (prevents backtracking).
- A unit will **not** move onto a field already occupied by a friendly unit.
- If two friendly units end up on the same field after deployment, one is pushed backward.

## Combat

### Ranged Battle

Executed first in each loop iteration. Each ranged unit on the board picks a random enemy unit within its range and attacks.

- **Archer**: targets enemies within 2 hexes (adjacent + double-adjacent).
- **Wizard**: targets any enemy on the board.
- **Ram**: targets enemies on adjacent hexes only.

Damage: `floor(rangedAttack * random())` — a random integer from 0 to rangedAttack-1.

### Melee Battle

Executed after ranged battles. When two units from different players occupy the same field, they fight:

1. Both units attack each other simultaneously.
2. Damage: `floor(meleeAttack * random())` — a random integer from 0 to meleeAttack-1.
3. Units with 0 melee attack (Wizard, Ram) deal no melee damage.

### Death

A unit dies when its life drops to 0 or below. Dead units move to the GRAVEYARD after each ranged or melee phase.

## Win Conditions

At the end of round 10, the player who holds the castle at (9,4) alone wins. An empty or contested castle means a draw. The game also ends if both players have no units in hand or on the board.

Scores track the battle independently of victory. A defeated unit awards its max HP to the opponent. Holding the castle alone awards 20 points per round and an extra 100 at the end.

## Game IDs and Multiplayer

Each game gets a random 16-character hex ID. Players also get unique random hex IDs. The game is created via the lobby page (create/join flow) and communication happens over a plain WebSocket (`/ws`). The server broadcasts unit position updates, battle animations (attacker, target, damage), and game state changes to both players in real time.
