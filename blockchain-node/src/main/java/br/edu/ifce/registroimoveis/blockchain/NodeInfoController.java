package br.edu.ifce.registroimoveis.blockchain;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NodeInfoController {
    private final NodeProperties node;
    private br.edu.ifce.registroimoveis.blockchain.replication.ProposalStore store;

    public NodeInfoController(NodeProperties node) {
        this.node = node;
    }
    @org.springframework.beans.factory.annotation.Autowired
    public NodeInfoController(NodeProperties node, br.edu.ifce.registroimoveis.blockchain.replication.ProposalStore store) {
        this(node); this.store = store;
    }

    @GetMapping("/api/node-info")
    public NodeInfo nodeInfo() {
        return new NodeInfo(node.id(), node.role());
    }

    @GetMapping("/internal/status")
    public NodeState state() { return new NodeState(node.id(), node.role(), store.state(), store.epoch(), store.processEpoch(), store.activated()); }
    public record NodeInfo(String nodeId, NodeProperties.Role role) { }
    public record NodeState(String nodeId, NodeProperties.Role role, String state, String storageEpoch, String processEpoch, boolean activated) { }
}
