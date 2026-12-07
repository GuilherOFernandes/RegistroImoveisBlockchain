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
        return page(model, "inicio", "Visão geral");
    }

    @GetMapping("/imoveis") public String properties(Model model) { return page(model, "imoveis", "Imóveis"); }
    @GetMapping("/imoveis/novo") public String register(Model model) { return page(model, "cadastro", "Cadastrar imóvel"); }
    @GetMapping("/transferencia") public String transfer(Model model) { return page(model, "transferencia", "Transferir propriedade"); }
    @GetMapping("/historico") public String history(Model model) { return page(model, "historico", "Histórico do imóvel"); }
    @GetMapping("/blockchain") public String chain(Model model) { return page(model, "blockchain", "Blockchain"); }
    @GetMapping("/integridade") public String integrity(Model model) { return page(model, "integridade", "Verificar integridade"); }
    @GetMapping("/nos") public String nodes(Model model) { return page(model, "nos", "Nós da rede"); }

    private String page(Model model, String page, String title) {
        model.addAttribute("instanceId", instance.id());
        model.addAttribute("page", page);
        model.addAttribute("pageTitle", title);
        return "index";
    }
}
