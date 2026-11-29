package br.edu.ifce.registroimoveis.blockchain;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NodeInfoController {
    private final NodeProperties node;

    public NodeInfoController(NodeProperties node) {
        this.node = node;
    }

    @GetMapping("/api/node-info")
    public NodeInfo nodeInfo() {
        return new NodeInfo(node.id(), node.role());
    }

    public record NodeInfo(String nodeId, NodeProperties.Role role) {
    }
}
