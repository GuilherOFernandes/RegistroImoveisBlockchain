package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyService;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyStateReconstructor;
import br.edu.ifce.registroimoveis.blockchain.storage.*;
import java.net.URI;
import java.util.*;
import org.springframework.stereotype.Component;

/** Transações locais persistem cadeia e protocolo juntos. Nenhum método faz chamadas HTTP. */
@Component
public class ProposalStore {
    private final NodeProperties node;
    private final BlockchainService blockchain;
    private final PropertyStateReconstructor reconstructor;
    private final NodeStorage storage;
    private final String nodeEpoch;
    private final String processEpoch = UUID.randomUUID().toString();
    private Map<String, StoredProposal> entries = new LinkedHashMap<>();
    private String coordinatorEpoch;
    private boolean activated;
    private long revision;
    private volatile String recoveryState = "VALIDA";

    public ProposalStore(NodeProperties node, BlockchainService blockchain, PropertyService properties, PropertyStateReconstructor reconstructor) {
        this.node = node; this.blockchain = blockchain; this.reconstructor = reconstructor;
        storage = blockchain.storage();
        nodeEpoch = storage == null ? UUID.randomUUID().toString() : storage.epoch();
        activated = storage == null;
        if (storage != null && storage.snapshot() != null && (storage.valid() || storage.recoverable())) {
            var state = storage.snapshot();
            for (var item : state.proposals()) { entries.put(item.proposal().proposalId(), item); }
            coordinatorEpoch = state.coordinatorEpoch(); activated = state.activated();
        }
    }

    /** Época da encarnação durável do volume; processEpoch muda a cada processo. */
    public String epoch() { return nodeEpoch; }
    public String processEpoch() { return processEpoch; }
    public boolean valid() { return storage == null || storage.valid(); }
    public String state() { return valid() ? recoveryState : "INTEGRIDADE_COMPROMETIDA"; }
    public void state(String value) { recoveryState = value; }
    public synchronized long revision() { return revision; }
    public synchronized boolean activated() { return activated; }
    public synchronized void activate() {
        requireValid();
        if (!activated) { commit(entries, blockchain.chain(), epoch(), true, false); }
    }
    private void requireValid() { if (storage != null) { storage.requireValid(); } }

    public synchronized RecoverySnapshot recoverySnapshot() {
        var raw = storage == null ? null : storage.snapshot();
        var chain = valid() ? blockchain.chain() : raw == null ? List.<Block>of() : raw.chain();
        return new RecoverySnapshot(node.id(), node.role(), epoch(), processEpoch(), valid(), activated, coordinatorEpoch,
                chain, List.copyOf(entries.values()));
    }

    synchronized ProposalStatus knownPreparation(BlockProposal proposal) {
        requireValid(); validateIdentity(proposal);
        var existing = entries.get(proposal.proposalId());
        if (existing == null) {
            if (!pendingIds().isEmpty()) { throw conflict("Existe outra proposta pendente de resolução."); }
            validateCandidate(proposal); return null;
        }
        match(existing, proposal);
        if (existing.state() == ProposalState.CANCELLED) { throw conflict("A proposta já foi cancelada."); }
        return status(proposal.proposalId());
    }

    public synchronized ProposalStatus prepare(BlockProposal proposal) {
        var known = knownPreparation(proposal);
        if (known != null) { return known; }
        if (node.role() == NodeProperties.Role.REPLICA && coordinatorEpoch != null && !coordinatorEpoch.equals(proposal.coordinatorEpoch())) {
            throw conflict("A proposta pertence a outra encarnação do coordenador.");
        }
        synchronized (blockchain) {
            validateCandidate(proposal);
            var next = copy();
            next.put(proposal.proposalId(), new StoredProposal(proposal, ProposalState.PREPARED, false, List.of(), List.of()));
            commit(next, blockchain.chain(), proposal.coordinatorEpoch(), activated, false);
        }
        return status(proposal.proposalId());
    }

    synchronized void contact(String id, URI target) {
        var old = entry(id); var targets = new LinkedHashSet<>(old.targets()); targets.add(target.toString());
        update(id, new StoredProposal(old.proposal(), old.state(), old.resolutionRequired(), old.votes(), List.copyOf(targets)));
    }
    synchronized List<URI> targets(String id) { return entry(id).targets().stream().map(URI::create).toList(); }

    synchronized void decideCommit(String id, List<ProposalStatus.Vote> votes) {
        var old = entry(id);
        if (old.state() != ProposalState.PREPARED || votes.isEmpty()) { throw conflict("A proposta não possui maioria preparada."); }
        update(id, new StoredProposal(old.proposal(), ProposalState.COMMIT_DECIDED, true, votes, old.targets()));
    }

    synchronized void refreshVote(String id, ProposalStatus.Vote vote) {
        var old = entry(id);
        if (old.state() != ProposalState.COMMIT_DECIDED) { throw conflict("Atualização exige decisão irrevogável pendente."); }
        var votes = new ArrayList<>(old.votes());
        votes.removeIf(item -> item.nodeId().equals(vote.nodeId()) || item.url().equals(vote.url()));
        votes.add(vote);
        update(id, new StoredProposal(old.proposal(), old.state(), true, votes, old.targets()));
    }

    synchronized void confirm(String id) {
        var old = entry(id);
        if (old.state() == ProposalState.CONFIRMED) { return; }
        if (old.state() == ProposalState.CANCELLED || node.role() == NodeProperties.Role.COORDENADOR && old.state() != ProposalState.COMMIT_DECIDED) {
            throw conflict("Não existe decisão compatível para confirmação.");
        }
        synchronized (blockchain) {
            var chain = new ArrayList<>(blockchain.chain()); chain.add(old.proposal().block());
            reconstructor.reconstruct(chain);
            var next = copy();
            next.put(id, new StoredProposal(old.proposal(), ProposalState.CONFIRMED, false, old.votes(), List.of()));
            commit(next, chain, coordinatorEpoch, activated, false);
        }
    }

    synchronized void cancel(BlockProposal proposal, boolean unresolved) {
        var existing = entries.get(proposal.proposalId());
        cancel(proposal, unresolved, unresolved && existing != null ? existing.targets().stream().map(URI::create).toList() : List.of());
    }
    synchronized void cancel(BlockProposal proposal, boolean unresolved, Collection<URI> targets) {
        requireValid(); validateIdentity(proposal);
        var old = entries.get(proposal.proposalId());
        if (old != null) {
            match(old, proposal);
            if (old.state() == ProposalState.COMMIT_DECIDED || old.state() == ProposalState.CONFIRMED) { throw conflict("Uma decisão de confirmação não pode ser desfeita."); }
        }
        var next = copy();
        next.put(proposal.proposalId(), new StoredProposal(proposal, ProposalState.CANCELLED, unresolved,
                old == null ? List.of() : old.votes(), targets.stream().map(URI::toString).distinct().toList()));
        commit(next, blockchain.chain(), proposal.coordinatorEpoch(), activated, false);
    }

    public synchronized ProposalStatus status(String id) {
        var entry = entry(id); var proposal = entry.proposal();
        return new ProposalStatus(id, proposal.coordinatorEpoch(), node.id(), epoch(), proposal.block().index(),
                proposal.block().hash(), entry.state(), entry.resolutionRequired(), entry.votes());
    }
    synchronized BlockProposal proposal(String id) { return entry(id).proposal(); }
    public synchronized List<String> pendingIds() {
        requireValid();
        return entries.entrySet().stream().filter(item -> item.getValue().state() == ProposalState.PREPARED
                || item.getValue().state() == ProposalState.COMMIT_DECIDED || item.getValue().resolutionRequired()).map(Map.Entry::getKey).toList();
    }
    synchronized void requireWritable() {
        requireValid();
        if (node.role() == NodeProperties.Role.COORDENADOR && !activated) {
            throw new ApiException(503, "NOS_EM_INICIALIZACAO", "A nova encarnação do coordenador aguarda a verificação das duas réplicas.");
        }
        var pending = pendingIds();
        if (!pending.isEmpty()) { throw new ApiException(503, "OPERACAO_PENDENTE", "Existe uma proposta que exige resolução antes de novas escritas.", pending.getFirst()); }
    }

    private void validateCandidate(BlockProposal proposal) {
        synchronized (blockchain) {
            var proposed = new ArrayList<>(blockchain.chain()); proposed.add(proposal.block());
            try { reconstructor.reconstruct(proposed); }
            catch (PropertyDomainException invalid) { throw new ApiException(409, "CANDIDATO_INVALIDO", invalid.getMessage()); }
        }
    }
    void validateIdentity(BlockProposal proposal) {
        if (proposal == null || proposal.block() == null || proposal.proposalId() == null
                || !proposal.proposalId().matches("[0-9a-f]{64}") || !proposal.proposalId().equals(proposal.block().hash()) || proposal.coordinatorEpoch() == null) {
            throw new ApiException(400, "PROPOSTA_INVALIDA", "A proposta deve identificar a época do coordenador e o hash do bloco.");
        }
        try { UUID.fromString(proposal.coordinatorEpoch()); }
        catch (IllegalArgumentException invalid) { throw new ApiException(400, "PROPOSTA_INVALIDA", "A época do coordenador é inválida."); }
    }

    /** HTTP já terminou; o número de revisão impede instalar uma resposta obtida antes de outra transação local. */
    public synchronized boolean installRecovered(RecoverySnapshot remote, long expectedRevision) {
        if (revision != expectedRevision) { return false; }
        if (!remote.valid() || remote.role() != NodeProperties.Role.COORDENADOR || !node.coordinatorId().equals(remote.nodeId())) {
            throw conflict("Fonte de recuperação inválida.");
        }
        UUID.fromString(remote.storageEpoch());
        if (coordinatorEpoch != null && !coordinatorEpoch.equals(remote.storageEpoch())) { throw conflict("O coordenador perdeu ou trocou sua encarnação durável."); }
        reconstructor.reconstruct(remote.chain());
        boolean damaged = !valid();
        if (damaged && (storage == null || !storage.recoverable())) { throw conflict("Não há evidências locais suficientes para recuperação automática."); }
        synchronized (blockchain) {
            var local = damaged ? storage.snapshot().chain() : blockchain.chain();
            if (remote.chain().size() < local.size()) { throw conflict("A fonte possui cadeia menor que o estado local."); }
            for (int i = 0; i < local.size(); i++) {
                boolean same = damaged ? local.get(i).hash().equals(remote.chain().get(i).hash()) : local.get(i).equals(remote.chain().get(i));
                if (!same) { throw conflict("As cadeias confirmadas possuem prefixos conflitantes."); }
            }
            var decisions = new LinkedHashMap<String, StoredProposal>();
            for (var item : remote.proposals()) { decisions.put(item.proposal().proposalId(), item); }
            var next = copy();
            for (var item : entries.values()) {
                var proposal = item.proposal(); var decision = decisions.get(proposal.proposalId());
                boolean included = proposal.block().index() < remote.chain().size()
                        && remote.chain().get((int) proposal.block().index()).equals(proposal.block());
                if (item.state() == ProposalState.CANCELLED && included) { throw conflict("A fonte confirma uma proposta cancelada localmente."); }
                if (item.state() == ProposalState.PREPARED) {
                    if (decision == null || !decision.proposal().equals(proposal)) { throw conflict("Preparo local sem decisão correspondente na fonte."); }
                    if (decision.state() == ProposalState.CANCELLED) {
                        next.put(proposal.proposalId(), new StoredProposal(proposal, ProposalState.CANCELLED, false, List.of(), List.of()));
                    } else if (decision.state() == ProposalState.CONFIRMED && included) {
                        next.put(proposal.proposalId(), new StoredProposal(proposal, ProposalState.CONFIRMED, false, item.votes(), List.of()));
                    }
                }
            }
            for (var item : remote.proposals()) {
                if (!remote.storageEpoch().equals(item.proposal().coordinatorEpoch())) { throw conflict("Época inválida nos metadados recebidos."); }
                if (item.state() == ProposalState.CONFIRMED || item.state() == ProposalState.CANCELLED) {
                    next.putIfAbsent(item.proposal().proposalId(), new StoredProposal(item.proposal(), item.state(), false, List.of(), List.of()));
                }
            }
            if (damaged || !local.equals(remote.chain()) || !entries.equals(next) || !Objects.equals(coordinatorEpoch, remote.storageEpoch())) {
                commit(next, remote.chain(), remote.storageEpoch(), true, damaged);
            }
            return true;
        }
    }

    private Map<String, StoredProposal> copy() { return new LinkedHashMap<>(entries); }
    private void update(String id, StoredProposal value) {
        requireValid(); var next = copy(); next.put(id, value);
        commit(next, blockchain.chain(), coordinatorEpoch, activated, false);
    }
    private void commit(Map<String, StoredProposal> next, List<Block> chain, String origin, boolean active, boolean recovery) {
        synchronized (blockchain) {
            reconstructor.reconstruct(chain);
            if (storage != null) {
                var snapshot = new NodeSnapshot(1, node.id(), node.role(), epoch(), active, origin, chain, List.copyOf(next.values()));
                storage.validateMetadata(snapshot);
                if (recovery) { storage.recover(snapshot); } else { storage.save(snapshot); }
            }
            blockchain.installCommitted(chain);
            entries = new LinkedHashMap<>(next); coordinatorEpoch = origin; activated = active; revision++;
        }
    }
    private StoredProposal entry(String id) {
        requireValid(); var entry = entries.get(id);
        if (entry == null) { throw new ApiException(404, "PROPOSTA_NAO_ENCONTRADA", "A proposta não foi encontrada neste armazenamento."); }
        return entry;
    }
    private void match(StoredProposal existing, BlockProposal proposal) {
        if (!existing.proposal().equals(proposal)) { throw conflict("A identificação está associada a outra proposta ou época."); }
    }
    private ApiException conflict(String message) { return new ApiException(409, "CONFLITO_DE_PROPOSTA", message); }
}
