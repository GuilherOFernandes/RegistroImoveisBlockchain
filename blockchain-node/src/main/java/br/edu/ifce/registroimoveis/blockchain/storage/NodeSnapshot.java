package br.edu.ifce.registroimoveis.blockchain.storage;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import java.util.List;

public record NodeSnapshot(int version, String nodeId, NodeProperties.Role role, String storageEpoch,
                           boolean activated, String coordinatorEpoch, List<Block> chain, List<StoredProposal> proposals) {
    public NodeSnapshot { chain = List.copyOf(chain); proposals = List.copyOf(proposals); }
}
