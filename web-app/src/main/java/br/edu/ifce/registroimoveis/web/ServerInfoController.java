package br.edu.ifce.registroimoveis.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ServerInfoController {
    private final InstanceProperties instance;

    public ServerInfoController(InstanceProperties instance) {
        this.instance = instance;
    }

    @GetMapping("/api/server-info")
    public ServerInfo serverInfo() {
        return new ServerInfo(instance.id());
    }

    public record ServerInfo(String instanceId) {
    }
}
