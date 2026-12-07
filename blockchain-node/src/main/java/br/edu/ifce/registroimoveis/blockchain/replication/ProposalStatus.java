package br.edu.ifce.registroimoveis.blockchain.replication;

import java.util.List;

public record ProposalStatus(String proposalId, String coordinatorEpoch, String nodeId, String nodeEpoch,
                             long index, String hash, ProposalState state, boolean resolutionRequired, List<Vote> votes) {
    public ProposalStatus { votes = List.copyOf(votes); }

    public record Vote(String nodeId, String nodeEpoch, String url) {
    }
}
