package de.oglimmer.yatdg.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class Player {
    private final String id;
    private final int index; // 0 or 1
    private final List<Unit> units = new ArrayList<>();
    private String selectedUnitId;
    private boolean done; // true when player has ended their turn
    private int score;
    private boolean connected;
    private boolean ai; // true when this player is controlled by the computer

    public Player(int index) {
        this.id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        this.index = index;
    }

    public String getId() { return id; }
    public int getIndex() { return index; }
    public List<Unit> getUnits() { return units; }
    public String getSelectedUnitId() { return selectedUnitId; }
    public void setSelectedUnitId(String selectedUnitId) { this.selectedUnitId = selectedUnitId; }
    public boolean isDone() { return done; }
    public void setDone(boolean done) { this.done = done; }
    public int getScore() { return score; }
    public void addScore(int points) { this.score += points; }
    public boolean isConnected() { return connected; }
    public void setConnected(boolean connected) { this.connected = connected; }
    public boolean isAi() { return ai; }
    public void setAi(boolean ai) { this.ai = ai; }

    public List<Unit> getHandUnits() {
        return units.stream().filter(u -> u.getArea() == Area.HAND).toList();
    }

    public List<Unit> getBoardUnits() {
        return units.stream().filter(u -> u.getArea() == Area.BOARD).toList();
    }

    public Unit getUnitById(String unitId) {
        return units.stream().filter(u -> u.getId().equals(unitId)).findFirst().orElse(null);
    }
}
