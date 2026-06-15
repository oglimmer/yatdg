package de.oglimmer.yatdg.controller;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.service.GameManager;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;
import java.util.Map;

@Controller
public class LobbyController {

    private final GameManager gameManager;

    public LobbyController(GameManager gameManager) {
        this.gameManager = gameManager;
    }

    @GetMapping("/")
    public String lobby(Model model) {
        model.addAttribute("waitingGames", gameManager.listWaitingGames());
        return "lobby";
    }

    @GetMapping("/api/games")
    @ResponseBody
    public List<Map<String, String>> listGames() {
        return gameManager.listWaitingGames().stream()
                .map(g -> Map.of("id", g.getId()))
                .toList();
    }

    @PostMapping("/games")
    public String createGame() {
        Game game = gameManager.createGame();
        String playerId = game.getPlayer(0).getId();
        return "redirect:/games/" + game.getId() + "/play?playerId=" + playerId;
    }

    @PostMapping("/games/vs-computer")
    public String createGameVsComputer() {
        Game game = gameManager.createGameVsComputer();
        String playerId = game.getPlayer(0).getId();
        return "redirect:/games/" + game.getId() + "/play?playerId=" + playerId;
    }

    @PostMapping("/games/{id}/join")
    public String joinGame(@PathVariable String id) {
        Game game = gameManager.joinGame(id);
        String playerId = game.getPlayer(1).getId();
        return "redirect:/games/" + game.getId() + "/play?playerId=" + playerId;
    }
}
