package de.oglimmer.yatdg.controller;

import de.oglimmer.yatdg.domain.Game;
import de.oglimmer.yatdg.service.GameManager;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class GamePageController {

    private final GameManager gameManager;

    public GamePageController(GameManager gameManager) {
        this.gameManager = gameManager;
    }

    @GetMapping("/games/{id}/play")
    public String gamePage(@PathVariable String id, @RequestParam String playerId, Model model) {
        Game game = gameManager.getGame(id);
        if (game == null) return "redirect:/";
        model.addAttribute("gameId", id);
        model.addAttribute("playerId", playerId);
        return "game";
    }
}
