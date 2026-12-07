package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.communication.NodePeerClient;
import br.edu.ifce.registroimoveis.blockchain.core.*;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClusterFixture {
    final URI coordinatorUrl = URI.create("http://coordinator:8080");
    final URI firstUrl = URI.create("http://replica1:8080");
    final URI secondUrl = URI.create("http://replica2:8080");
    final NodePeerClient peers = mock(NodePeerClient.class);
    final Node coordinator = new Node("COORD", NodeProperties.Role.COORDENADOR);
    final Node first = new Node("REP-1", NodeProperties.Role.REPLICA);
    final Node second = new Node("REP-2", NodeProperties.Role.REPLICA);
    final MajorityCoordinator majority = new MajorityCoordinator(coordinator.settings, coordinator.store, coordinator.properties, peers);
    final Set<URI> offline = new HashSet<>();
    final Set<URI> prepareBeforeTimeout = new HashSet<>();
    final Set<URI> prepareResponseLost = new HashSet<>();
    final Set<URI> confirmBeforeTimeout = new HashSet<>();
    final Set<URI> confirmResponseLost = new HashSet<>();
    final Set<URI> statusUnavailable = new HashSet<>();
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    ClusterFixture() {
        when(peers.prepare(any(), any())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            BlockProposal proposal = call.getArgument(1);
            connected(uri);
            if (prepareBeforeTimeout.contains(uri)) { throw uncertain(); }
            var receipt = target(uri).protocol.prepare(proposal);
            if (prepareResponseLost.contains(uri)) { throw uncertain(); }
            return receipt;
        });
        when(peers.confirm(any(), any())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            connected(uri);
            if (confirmBeforeTimeout.contains(uri)) { throw uncertain(); }
            var receipt = target(uri).protocol.confirm(call.getArgument(1));
            if (confirmResponseLost.contains(uri)) { throw uncertain(); }
            return receipt;
        });
        when(peers.cancel(any(), any())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            connected(uri);
            return target(uri).protocol.cancel(call.getArgument(1));
        });
        when(peers.proposalStatus(any(), anyString())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            connected(uri);
            if (statusUnavailable.contains(uri)) { throw uncertain(); }
            return (uri.equals(coordinatorUrl) ? coordinator : target(uri)).store.status(call.getArgument(1));
        });
    }

    Node target(URI uri) { return uri.equals(firstUrl) ? first : second; }
    void connected(URI uri) {
        if (offline.contains(uri)) { throw new ApiException(503, "FALHA_DE_CONEXAO", "Conexão indisponível no teste."); }
    }
    ApiException uncertain() { return new ApiException(503, "RESULTADO_REMOTO_INCERTO", "Resposta perdida no teste."); }
    RegisterPropertyRequest registration(String id) { return new RegisterPropertyRequest(id, "Rua A, 100", "Maria"); }
    BlockProposal candidate(String id) {
        var block = coordinator.properties.prepareRegistration(registration(id));
        return new BlockProposal(block.hash(), coordinator.store.epoch(), block);
    }

    final class Node {
        final NodeProperties settings;
        final HashGenerator hashes = new HashGenerator();
        final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
        final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);
        final BlockchainService chain = new BlockchainService(hashes, genesis, validator);
        final PropertyStateReconstructor reconstructor = new PropertyStateReconstructor(validator);
        final PropertyService properties = new PropertyService(chain, reconstructor);
        final ProposalStore store;
        final ReplicaProtocol protocol;

        Node(String id, NodeProperties.Role role) {
            settings = new NodeProperties(id, role, coordinatorUrl, List.of(firstUrl, secondUrl), Path.of("data"), "COORD");
            store = new ProposalStore(settings, chain, properties, reconstructor);
            protocol = new ReplicaProtocol(settings, store, peers);
        }
    }
}
