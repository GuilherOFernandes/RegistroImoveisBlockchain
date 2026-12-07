package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyService;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyStateReconstructor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Memória provisória e decisões ficam fora da cadeia confirmada. Nenhum método faz chamadas HTTP. */
@Component
public class ProposalStore {
    private final NodeProperties node;
    private final BlockchainService blockchain;
    private final PropertyService properties;
    private final PropertyStateReconstructor reconstructor;
    private final String nodeEpoch = UUID.randomUUID().toString();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private String active;

    public ProposalStore(NodeProperties node, BlockchainService blockchain, PropertyService properties, PropertyStateReconstructor reconstructor) {
        this.node = node;
        this.blockchain = blockchain;
        this.properties = properties;
        this.reconstructor = reconstructor;
    }

    public String epoch() { return nodeEpoch; }

    /** Consulta local curta; nenhuma chamada HTTP mantém o monitor do armazenamento. */
    synchronized ProposalStatus knownPreparation(BlockProposal proposal) {
        validateIdentity(proposal);
        var existing = entries.get(proposal.proposalId());
        if (existing == null) {
            if (active != null) { throw conflict("Existe outra proposta pendente de resolução."); }
            validateCandidate(proposal);
            return null;
        }
        match(existing, proposal);
        if (existing.state == ProposalState.CANCELLED) { throw conflict("A proposta já foi cancelada."); }
        return status(proposal.proposalId());
    }

    public synchronized ProposalStatus prepare(BlockProposal proposal) {
        validateIdentity(proposal);
        var existing = entries.get(proposal.proposalId());
        if (existing != null) {
            match(existing, proposal);
            if (existing.state == ProposalState.CANCELLED) { throw conflict("A proposta já foi cancelada."); }
            return status(proposal.proposalId());
        }
        if (active != null) { throw conflict("Existe outra proposta pendente de resolução."); }
        synchronized (blockchain) {
            validateCandidate(proposal);
            entries.put(proposal.proposalId(), new Entry(proposal));
            active = proposal.proposalId();
        }
        return status(proposal.proposalId());
    }

    synchronized void decideCommit(String id, List<ProposalStatus.Vote> votes) {
        var entry = entry(id);
        if (entry.state != ProposalState.PREPARED || votes.isEmpty()) { throw conflict("A proposta não possui maioria de armazenamento preparada."); }
        entry.votes = List.copyOf(votes);
        entry.state = ProposalState.COMMIT_DECIDED;
        entry.resolutionRequired = true;
    }

    synchronized void confirm(String id) {
        var entry = entry(id);
        if (entry.state == ProposalState.CONFIRMED) { return; }
        if (entry.state == ProposalState.CANCELLED) { throw conflict("Uma proposta cancelada não pode ser confirmada."); }
        if (node.role() == NodeProperties.Role.COORDENADOR && entry.state != ProposalState.COMMIT_DECIDED) {
            throw conflict("Não existe uma decisão de confirmação para esta proposta.");
        }
        synchronized (blockchain) {
            properties.includeLocal(entry.proposal.block());
            entry.state = ProposalState.CONFIRMED;
            entry.resolutionRequired = false;
            if (id.equals(active)) { active = null; }
        }
    }

    synchronized void cancel(BlockProposal proposal, boolean unresolved) {
        validateIdentity(proposal);
        var entry = entries.get(proposal.proposalId());
        if (entry == null) {
            entry = new Entry(proposal);
            entries.put(proposal.proposalId(), entry);
        } else { match(entry, proposal); }
        if (entry.state == ProposalState.COMMIT_DECIDED || entry.state == ProposalState.CONFIRMED) {
            throw conflict("Uma decisão de confirmação não pode ser desfeita.");
        }
        entry.state = ProposalState.CANCELLED;
        entry.resolutionRequired = unresolved;
        if (unresolved) { active = proposal.proposalId(); }
        else if (proposal.proposalId().equals(active)) { active = null; }
    }

    public synchronized ProposalStatus status(String id) {
        var entry = entry(id);
        var proposal = entry.proposal;
        return new ProposalStatus(id, proposal.coordinatorEpoch(), node.id(), nodeEpoch, proposal.block().index(),
                proposal.block().hash(), entry.state, entry.resolutionRequired, entry.votes);
    }

    private void validateCandidate(BlockProposal proposal) {
        synchronized (blockchain) {
            var proposed = new ArrayList<>(blockchain.chain());
            proposed.add(proposal.block());
            try { reconstructor.reconstruct(proposed); }
            catch (PropertyDomainException invalid) { throw new ApiException(409, "CANDIDATO_INVALIDO", invalid.getMessage()); }
        }
    }

    synchronized BlockProposal proposal(String id) { return entry(id).proposal; }

    synchronized void requireWritable() {
        if (active != null) {
            throw new ApiException(503, "OPERACAO_PENDENTE", "Existe uma proposta que exige resolução antes de novas escritas.", active);
        }
    }

    void validateIdentity(BlockProposal proposal) {
        if (proposal == null || proposal.block() == null || proposal.proposalId() == null
                || !proposal.proposalId().matches("[0-9a-f]{64}") || !proposal.proposalId().equals(proposal.block().hash())
                || proposal.coordinatorEpoch() == null) {
            throw new ApiException(400, "PROPOSTA_INVALIDA", "A proposta deve identificar a época do coordenador e o hash do bloco.");
        }
        try { UUID.fromString(proposal.coordinatorEpoch()); }
        catch (IllegalArgumentException invalid) { throw new ApiException(400, "PROPOSTA_INVALIDA", "A época do coordenador é inválida."); }
    }

    private Entry entry(String id) {
        var entry = entries.get(id);
        if (entry == null) { throw new ApiException(404, "PROPOSTA_NAO_ENCONTRADA", "A proposta não foi encontrada neste processo."); }
        return entry;
    }

    private void match(Entry entry, BlockProposal proposal) {
        if (!entry.proposal.equals(proposal)) { throw conflict("A identificação já está associada a outra proposta ou época."); }
    }

    private ApiException conflict(String message) { return new ApiException(409, "CONFLITO_DE_PROPOSTA", message); }

    private static final class Entry {
        final BlockProposal proposal;
        ProposalState state = ProposalState.PREPARED;
        boolean resolutionRequired;
        List<ProposalStatus.Vote> votes = List.of();
        Entry(BlockProposal proposal) { this.proposal = proposal; }
    }
}
