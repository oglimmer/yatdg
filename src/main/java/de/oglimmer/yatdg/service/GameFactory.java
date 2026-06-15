package de.oglimmer.yatdg.service;

import de.oglimmer.yatdg.domain.*;
import org.springframework.stereotype.Component;

@Component
public class GameFactory {

    public Game createGame() {
        Board board = MapDefinition.createBoard();
        Game game = new Game(board);

        Player p0 = new Player(0);
        addDefaultUnits(p0);
        game.getPlayers()[0] = p0;

        return game;
    }

    public void addSecondPlayer(Game game) {
        Player p1 = new Player(1);
        addDefaultUnits(p1);
        game.getPlayers()[1] = p1;
        game.setPhase(GamePhase.DEPLOYING);
    }

    public void addAiPlayer(Game game) {
        Player p1 = new Player(1);
        addDefaultUnits(p1);
        p1.setAi(true);
        p1.setConnected(true);
        game.getPlayers()[1] = p1;
        game.setPhase(GamePhase.DEPLOYING);
    }

    private void addDefaultUnits(Player player) {
        player.getUnits().add(new Unit(UnitType.SWORDMAN, player.getIndex()));
        player.getUnits().add(new Unit(UnitType.SWORDMAN, player.getIndex()));
        player.getUnits().add(new Unit(UnitType.ARCHER, player.getIndex()));
        player.getUnits().add(new Unit(UnitType.WIZARD, player.getIndex()));
        player.getUnits().add(new Unit(UnitType.RAM, player.getIndex()));
    }
}
