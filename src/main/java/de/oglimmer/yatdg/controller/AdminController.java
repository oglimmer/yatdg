package de.oglimmer.yatdg.controller;

import de.oglimmer.yatdg.service.GameManager;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final GameManager gameManager;

    public AdminController(GameManager gameManager) {
        this.gameManager = gameManager;
    }

    @GetMapping
    public String adminPage(Model model) {
        model.addAttribute("games", gameManager.listAllGames());
        return "admin";
    }

    @PostMapping("/games/{id}/delete")
    public String deleteGame(@PathVariable String id) {
        gameManager.removeGame(id);
        return "redirect:/admin";
    }
}
