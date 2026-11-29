package br.edu.ifce.registroimoveis.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {
    private final InstanceProperties instance;

    public HomeController(InstanceProperties instance) {
        this.instance = instance;
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("instanceId", instance.id());
        return "index";
    }
}
