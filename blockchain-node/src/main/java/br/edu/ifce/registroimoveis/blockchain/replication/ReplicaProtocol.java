package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.communication.NodePeerClient;
import org.springframework.stereotype.Service;

@Service
public class ReplicaProtocol {
    private final NodeProperties node;
    private final ProposalStore store;
    private final NodePeerClient peers;

    public ReplicaProtocol(NodeProperties node, ProposalStore store, NodePeerClient peers) {
        this.node = node; this.store = store; this.peers = peers;
    }

    public ProposalStatus prepare(BlockProposal proposal) {
        requireReplica();
        var known = store.knownPreparation(proposal);
        if (known != null) { return known; }
        var current = decision(proposal);
        if (current.state() != ProposalState.PREPARED && current.state() != ProposalState.COMMIT_DECIDED
                && current.state() != ProposalState.CONFIRMED) { throw conflict(); }
        // A consulta remota ocorre sem monitores locais. prepare revalida conflitos e cancelamentos.
        return store.prepare(proposal);
    }

    public ProposalStatus confirm(BlockProposal proposal) {
        requireReplica();
        store.validateIdentity(proposal);
        if (!store.proposal(proposal.proposalId()).equals(proposal)) { throw conflict(); }
        var current = store.status(proposal.proposalId());
        if (current.state() == ProposalState.CONFIRMED) { return current; }
        if (current.state() == ProposalState.CANCELLED) { throw conflict(); }
        var decision = decision(proposal);
        if ((decision.state() != ProposalState.COMMIT_DECIDED && decision.state() != ProposalState.CONFIRMED)
                || decision.votes().isEmpty()) { throw conflict(); }
        for (var vote : decision.votes()) {
            if (vote.nodeId().equals(node.id()) && !vote.nodeEpoch().equals(store.epoch())) { throw conflict(); }
        }
        store.confirm(proposal.proposalId());
        return store.status(proposal.proposalId());
    }

    public ProposalStatus cancel(BlockProposal proposal) {
        requireReplica();
        store.validateIdentity(proposal);
        try {
            var known = store.status(proposal.proposalId());
            if (!store.proposal(proposal.proposalId()).equals(proposal)) { throw conflict(); }
            if (known.state() == ProposalState.CANCELLED) { return known; }
            if (known.state() == ProposalState.CONFIRMED) { throw conflict(); }
        } catch (ApiException absent) {
            if (absent.status() != 404) { throw absent; }
        }
        var decision = decision(proposal);
        if (decision.state() != ProposalState.CANCELLED) { throw conflict(); }
        store.cancel(proposal, false);
        return store.status(proposal.proposalId());
    }

    private ProposalStatus decision(BlockProposal proposal) {
        ProposalStatus decision;
        try { decision = peers.proposalStatus(node.coordinatorUrl(), proposal.proposalId()); }
        catch (ApiException failure) {
            if (failure.status() == 404) { throw conflict(); }
            throw failure;
        }
        if (!node.coordinatorId().equals(decision.nodeId())
                || !proposal.coordinatorEpoch().equals(decision.nodeEpoch())
                || !proposal.coordinatorEpoch().equals(decision.coordinatorEpoch())
                || !proposal.proposalId().equals(decision.proposalId()) || !proposal.block().hash().equals(decision.hash())
                || proposal.block().index() != decision.index()) { throw conflict(); }
        return decision;
    }

    private void requireReplica() {
        if (node.role() != NodeProperties.Role.REPLICA) {
            throw new ApiException(409, "FUNCAO_INCOMPATIVEL", "Somente réplicas recebem mensagens de preparação, confirmação e cancelamento.");
        }
    }

    private ApiException conflict() { return new ApiException(409, "CONFLITO_DE_PROPOSTA", "A proposta não corresponde a uma decisão válida do coordenador atual."); }
}
