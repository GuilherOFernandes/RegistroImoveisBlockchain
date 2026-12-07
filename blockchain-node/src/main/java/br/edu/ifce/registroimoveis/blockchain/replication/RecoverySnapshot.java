package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.storage.StoredProposal;
import java.util.List;

public record RecoverySnapshot(String nodeId, NodeProperties.Role role, String storageEpoch, String processEpoch,
                               boolean valid, boolean activated, String coordinatorEpoch,
                               List<Block> chain, List<StoredProposal> proposals) {
    public RecoverySnapshot { chain = List.copyOf(chain); proposals = List.copyOf(proposals); }
}
