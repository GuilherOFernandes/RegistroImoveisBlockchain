package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.NodePeerClient;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class NodeRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(NodeRecovery.class);
    private final NodeProperties node;
    private final ProposalStore store;
    private final NodePeerClient peers;
    private final MajorityCoordinator coordinator;
    private final ReplicaProtocol replica;
    private final AtomicBoolean running = new AtomicBoolean();

    public NodeRecovery(NodeProperties node, ProposalStore store, NodePeerClient peers, MajorityCoordinator coordinator, ReplicaProtocol replica) {
        this.node = node; this.store = store; this.peers = peers; this.coordinator = coordinator; this.replica = replica;
    }

    @Scheduled(fixedDelayString = "${blockchain.recovery.interval-ms:5000}", initialDelayString = "${blockchain.recovery.initial-delay-ms:1000}")
    public void tick() {
        if (!running.compareAndSet(false, true)) { return; }
        try {
            if (node.role() == NodeProperties.Role.COORDENADOR) { recoverCoordinator(); }
            else { recoverReplica(); }
        } catch (ApiException failure) {
            if (store.valid()) { store.state(failure.status() == 409 ? "DIVERGENTE" : "COORDENADOR_INDISPONIVEL"); }
            LOG.debug("Recuperação adiada no nó {}: {}.", node.id(), failure.code());
        } catch (RuntimeException failure) {
            if (store.valid()) { store.state("RECUPERACAO_BLOQUEADA"); }
            LOG.error("Recuperação bloqueada no nó {} ({}).", node.id(), failure.getClass().getSimpleName());
        } finally { running.set(false); }
    }

    private void recoverCoordinator() {
        if (!store.valid()) { return; }
        if (!store.activated()) {
            var ids = new HashSet<String>();
            for (var url : node.replicaUrls()) {
                var remote = peers.recovery(url);
                if (!remote.valid() || remote.role() != NodeProperties.Role.REPLICA || node.id().equals(remote.nodeId())
                        || !ids.add(remote.nodeId()) || remote.chain().size() != 1
                        || !remote.chain().equals(store.recoverySnapshot().chain())
                        || remote.coordinatorEpoch() != null && !remote.coordinatorEpoch().equals(store.epoch())
                        || !remote.proposals().isEmpty()) {
                    throw new ApiException(409, "INICIALIZACAO_INCOMPATIVEL", "A nova encarnação do coordenador não pode substituir o histórico das réplicas.");
                }
            }
            if (ids.size() != 2) { return; }
            store.activate();
        }
        for (var id : store.pendingIds()) { coordinator.resolve(id); }
        store.state("VALIDA");
    }

    private void recoverReplica() {
        long revision = store.revision();
        // A rede é consultada sem os monitores do armazenamento ou da cadeia.
        var remote = peers.recovery(node.coordinatorUrl());
        store.state("RECUPERANDO");
        if (!store.installRecovered(remote, revision)) { if (store.valid()) { store.state("VALIDA"); } return; }
        for (var decision : remote.proposals()) {
            if (decision.state() == ProposalState.COMMIT_DECIDED) { replica.prepare(decision.proposal()); }
        }
        for (var id : store.pendingIds()) {
            var proposal = store.proposal(id);
            var decision = peers.proposalStatus(node.coordinatorUrl(), id);
            if (decision.state() == ProposalState.CANCELLED) { replica.cancel(proposal); }
            else if (decision.state() == ProposalState.COMMIT_DECIDED || decision.state() == ProposalState.CONFIRMED) { replica.confirm(proposal); }
        }
        store.state("VALIDA");
    }
}
