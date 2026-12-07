package br.edu.ifce.registroimoveis.blockchain.storage;

import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.replication.ProposalState;
import br.edu.ifce.registroimoveis.blockchain.replication.ProposalStatus;
import java.util.List;

public record StoredProposal(BlockProposal proposal, ProposalState state, boolean resolutionRequired,
                             List<ProposalStatus.Vote> votes, List<String> targets) {
    public StoredProposal { votes = List.copyOf(votes); targets = List.copyOf(targets); }
}
