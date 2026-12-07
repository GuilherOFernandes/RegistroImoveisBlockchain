package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.communication.NodePeerClient;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class MajorityCoordinator {
    private static final Logger LOG = LoggerFactory.getLogger(MajorityCoordinator.class);
    private final NodeProperties node;
    private final ProposalStore store;
    private final PropertyService properties;
    private final NodePeerClient peers;
    // Este monitor serializa escritas, mas não é utilizado pelas consultas ou pela cadeia.
    private final Object writes = new Object();


    public MajorityCoordinator(NodeProperties node, ProposalStore store, PropertyService properties, NodePeerClient peers) {
        this.node = node; this.store = store; this.properties = properties; this.peers = peers;
    }

    public ConfirmedOperation register(RegisterPropertyRequest request) { return execute(() -> properties.prepareRegistration(request)); }
    public ConfirmedOperation transfer(TransferPropertyRequest request) { return execute(() -> properties.prepareTransfer(request)); }
    public void requireReadable() {
        if (node.role() == NodeProperties.Role.COORDENADOR && store.valid() && !store.activated()) {
            throw new ApiException(503, "NOS_EM_INICIALIZACAO", "A nova encarnação do coordenador ainda não possui histórico autoritativo verificado.");
        }
    }

    private ConfirmedOperation execute(Supplier<Block> create) {
        synchronized (writes) {
            requireCoordinator();
            store.requireWritable();
            var candidate = create.get();
            var proposal = new BlockProposal(candidate.hash(), store.epoch(), candidate);
            store.prepare(proposal);
            var votes = new ArrayList<ProposalStatus.Vote>();
            var uncertain = new LinkedHashSet<URI>();
            var contacted = new LinkedHashSet<URI>();
            try {
                for (var replica : node.replicaUrls()) {
                    contacted.add(replica);
                    store.contact(proposal.proposalId(), replica);
                    ProposalStatus receipt = null;
                    try { receipt = peers.prepare(replica, proposal); }
                    catch (ApiException failure) {
                        if (failure.status() == 409 || failure.status() == 400 || failure.code().equals("FALHA_DE_CONEXAO")) { continue; }
                        try { receipt = peers.proposalStatus(replica, proposal.proposalId()); }
                        catch (ApiException unknown) { uncertain.add(replica); }
                    }
                    var storedReceipt = receipt;
                    if (matches(receipt, proposal) && receipt.state() == ProposalState.PREPARED
                            && !receipt.nodeId().equals(node.id()) && votes.stream().noneMatch(v -> v.nodeId().equals(storedReceipt.nodeId()))) {
                        votes.add(new ProposalStatus.Vote(receipt.nodeId(), receipt.nodeEpoch(), replica.toString()));
                    } else { uncertain.add(replica); }
                }

                if (votes.isEmpty()) {
                    cancelUnconfirmed(proposal, uncertain);
                    if (store.status(proposal.proposalId()).resolutionRequired()) {
                        throw new ApiException(503, "CANCELAMENTO_PENDENTE", "A proposta foi cancelada sem decisão de confirmação; a limpeza remota exige resolução.", proposal.proposalId());
                    }
                    throw new ApiException(503, "SEM_MAIORIA", "Nenhuma réplica confirmou armazenamento. A proposta foi cancelada e não alterou a cadeia confirmada.");
                }
                store.decideCommit(proposal.proposalId(), votes);
                completeDecision(proposal);
                return result(proposal);
            } catch (RuntimeException failure) {
                if (!store.valid()) { throw failure; }
                var state = store.status(proposal.proposalId()).state();
                if (state == ProposalState.PREPARED) {
                    try { cancelUnconfirmed(proposal, contacted); }
                    catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                }
                if (failure instanceof ApiException expected) { throw expected; }
                LOG.error("Falha inesperada no fluxo da proposta {} no estado {}.", proposal.proposalId(), state, failure);
                boolean decided = state == ProposalState.COMMIT_DECIDED || state == ProposalState.CONFIRMED;
                throw new ApiException(decided ? 503 : 500, decided ? "RESULTADO_INCERTO" : "ERRO_INTERNO",
                        decided ? "Existe uma decisão de confirmação que exige verificação. Não repita a operação."
                                : "O fluxo foi interrompido; consulte a proposta e resolva eventual cancelamento pendente.",
                        proposal.proposalId(), failure);
            }
        }
    }

    public ProposalStatus resolve(String id) {
        synchronized (writes) {
            requireCoordinator();
            var proposal = store.proposal(id);
            var status = store.status(id);
            if (status.state() == ProposalState.COMMIT_DECIDED || status.state() == ProposalState.CONFIRMED) { completeDecision(proposal); }
            else if (status.state() == ProposalState.CANCELLED) { cancelUnconfirmed(proposal, store.targets(id)); }
            else if (status.state() == ProposalState.PREPARED) {
                // O monitor exclui um fluxo de escrita ainda executando esta proposta.
                cancelUnconfirmed(proposal, store.targets(id).isEmpty() ? node.replicaUrls() : store.targets(id));
            }
            return store.status(id);
        }
    }

    private void completeDecision(BlockProposal proposal) {
        var decision = store.status(proposal.proposalId());
        boolean confirmed = decision.state() == ProposalState.CONFIRMED;
        for (var uri : node.replicaUrls()) {
            ProposalStatus receipt = null;
            var vote = decision.votes().stream().filter(value -> value.url().equals(uri.toString())).findFirst();
            try { receipt = peers.confirm(uri, proposal); }
            catch (ApiException failure) {
                try { receipt = peers.proposalStatus(uri, proposal.proposalId()); }
                catch (ApiException unknown) { /* A decisão permanece registrada; nunca é cancelada aqui. */ }
            }
            if (receipt != null && matches(receipt, proposal) && receipt.state() == ProposalState.PREPARED
                    && vote.isPresent() && vote.get().nodeId().equals(receipt.nodeId())
                    && !vote.get().nodeEpoch().equals(receipt.nodeEpoch()) && decision.state() == ProposalState.COMMIT_DECIDED) {
                // Volume recriado: exige novo ACK durável antes de vincular o voto à nova encarnação.
                try {
                    var prepared = peers.prepare(uri, proposal);
                    if (matches(prepared, proposal) && prepared.state() == ProposalState.PREPARED) {
                        store.refreshVote(proposal.proposalId(), new ProposalStatus.Vote(prepared.nodeId(), prepared.nodeEpoch(), uri.toString()));
                        decision = store.status(proposal.proposalId());
                        vote = decision.votes().stream().filter(value -> value.url().equals(uri.toString())).findFirst();
                        receipt = peers.confirm(uri, proposal);
                    }
                } catch (ApiException unresolved) { receipt = null; }
            }
            if (matches(receipt, proposal) && receipt.state() == ProposalState.CONFIRMED
                    && !node.id().equals(receipt.nodeId())
                    && (vote.isEmpty() || (vote.get().nodeId().equals(receipt.nodeId()) && vote.get().nodeEpoch().equals(receipt.nodeEpoch())))) { confirmed = true; }
        }
        if (!confirmed) {
            throw new ApiException(503, "RESULTADO_INCERTO", "Existe decisão de confirmação, mas não foi possível verificar sua aplicação remota. Não repita a operação.", proposal.proposalId());
        }
        try { store.confirm(proposal.proposalId()); }
        catch (RuntimeException failure) {
            LOG.error("Falha na aplicação local da decisão da proposta {}.", proposal.proposalId(), failure);
            throw new ApiException(503, "RESULTADO_INCERTO", "A decisão foi registrada, mas sua aplicação local exige resolução.", proposal.proposalId(), failure);
        }
    }

    private void cancelUnconfirmed(BlockProposal proposal, Collection<URI> uncertain) {
        var remaining = new LinkedHashSet<>(uncertain);

        store.cancel(proposal, !remaining.isEmpty(), remaining);
        RuntimeException unexpected = null;
        for (var uri : new LinkedHashSet<>(uncertain)) {
            try {
                var receipt = peers.cancel(uri, proposal);
                if (matches(receipt, proposal) && receipt.state() == ProposalState.CANCELLED) { remaining.remove(uri); }
            } catch (ApiException unavailable) { /* Mantém o destino para a próxima rodada. */ }
            catch (RuntimeException failure) {
                if (unexpected == null) { unexpected = failure; }
                else if (unexpected != failure) { unexpected.addSuppressed(failure); }
            }
        }

        store.cancel(proposal, !remaining.isEmpty(), remaining);
        if (unexpected != null) {
            LOG.error("Falha inesperada no cancelamento da proposta {}.", proposal.proposalId(), unexpected);
            throw new ApiException(500, "ERRO_INTERNO", "Falha na limpeza remota; a proposta exige resolução.", proposal.proposalId(), unexpected);
        }
    }

    private boolean matches(ProposalStatus receipt, BlockProposal proposal) {
        return receipt != null && proposal.proposalId().equals(receipt.proposalId())
                && proposal.coordinatorEpoch().equals(receipt.coordinatorEpoch()) && proposal.block().hash().equals(receipt.hash())
                && proposal.block().index() == receipt.index() && receipt.nodeId() != null && !receipt.nodeId().isBlank()
                && receipt.nodeEpoch() != null && !receipt.nodeEpoch().isBlank();
    }

    private ConfirmedOperation result(BlockProposal proposal) {
        var id = proposal.block().data().path("imovelId").asText();
        var property = properties.list().stream().filter(value -> value.imovelId().equals(id)).findFirst().orElseThrow();
        return new ConfirmedOperation(proposal.proposalId(), proposal.block(), property, "Operação confirmada pelo coordenador e por pelo menos uma réplica.");
    }

    private void requireCoordinator() {
        if (node.role() != NodeProperties.Role.COORDENADOR) { throw new ApiException(409, "FUNCAO_INCOMPATIVEL", "Somente o coordenador pode ordenar escritas imobiliárias."); }
    }

    public record ConfirmedOperation(String propostaId, Block bloco, Property imovel, String mensagem) {
    }
}
