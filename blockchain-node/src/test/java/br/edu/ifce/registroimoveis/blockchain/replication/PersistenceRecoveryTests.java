package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.*;
import br.edu.ifce.registroimoveis.blockchain.core.*;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import br.edu.ifce.registroimoveis.blockchain.storage.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PersistenceRecoveryTests {
    @TempDir Path directory;
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final URI c = URI.create("http://coord:8080"), a = URI.create("http://rep1:8080"), b = URI.create("http://rep2:8080");
    final NodePeerClient peers = mock(NodePeerClient.class);
    final Set<URI> offline = new HashSet<>();
    Node coordinator, first, second;

    @BeforeEach void setup() {
        coordinator = new Node("COORD", NodeProperties.Role.COORDENADOR);
        first = new Node("REP1", NodeProperties.Role.REPLICA); second = new Node("REP2", NodeProperties.Role.REPLICA);
        coordinator.store.activate();
        when(peers.prepare(any(), any())).thenAnswer(call -> { connected(call.getArgument(0)); return target(call.getArgument(0)).protocol.prepare(call.getArgument(1)); });
        when(peers.confirm(any(), any())).thenAnswer(call -> { connected(call.getArgument(0)); return target(call.getArgument(0)).protocol.confirm(call.getArgument(1)); });
        when(peers.cancel(any(), any())).thenAnswer(call -> { connected(call.getArgument(0)); return target(call.getArgument(0)).protocol.cancel(call.getArgument(1)); });
        when(peers.proposalStatus(any(), anyString())).thenAnswer(call -> { connected(call.getArgument(0)); return target(call.getArgument(0)).store.status(call.getArgument(1)); });
        when(peers.recovery(any())).thenAnswer(call -> { connected(call.getArgument(0)); return target(call.getArgument(0)).store.recoverySnapshot(); });
    }
    @AfterEach void close() throws Exception { coordinator.close(); first.close(); second.close(); }
    Node target(URI uri) { return uri.equals(c) ? coordinator : uri.equals(a) ? first : second; }
    void connected(URI uri) { if (offline.contains(uri)) { throw new ApiException(503, "FALHA_DE_CONEXAO", "Nó indisponível no cenário."); } }
    RegisterPropertyRequest request(String id) { return new RegisterPropertyRequest(id, "Rua São José", "José Silva"); }
    BlockProposal candidate() { var block = coordinator.properties.prepareRegistration(request("IMV001")); return new BlockProposal(block.hash(), coordinator.store.epoch(), block); }
    void restartCoordinator() throws Exception { coordinator.close(); coordinator = new Node("COORD", NodeProperties.Role.COORDENADOR); }
    void restartFirst() throws Exception { first.close(); first = new Node("REP1", NodeProperties.Role.REPLICA); }

    @Test void firstStartupCreatesMarkerAndDurableDeterministicGenesis() throws Exception {
        assertThat(Files.exists(coordinator.storage.file())).isTrue();
        assertThat(Files.exists(coordinator.storage.file().resolveSibling("initialized.json"))).isTrue();
        assertThat(mapper.readTree(Files.readAllBytes(coordinator.storage.file())).path("chain").size()).isEqualTo(1);
        var before = coordinator.chain.chain(); restartCoordinator();
        assertThat(coordinator.chain.chain()).isEqualTo(before);
    }

    @Test void registrationTransfersHashesTimestampsUnicodeAndStateSurviveAllRestarts() throws Exception {
        coordinator.majority.register(request("IMV001"));
        coordinator.majority.transfer(new TransferPropertyRequest("IMV001", "João Santos"));
        coordinator.majority.transfer(new TransferPropertyRequest("IMV001", "Ana"));
        var before = coordinator.chain.chain(); var history = coordinator.properties.history("IMV001");
        var epoch = coordinator.store.epoch(); var process = coordinator.store.processEpoch();
        restartCoordinator(); restartFirst(); second.close(); second = new Node("REP2", NodeProperties.Role.REPLICA);
        assertThat(coordinator.store.epoch()).isEqualTo(epoch);
        assertThat(coordinator.store.processEpoch()).isNotEqualTo(process);
        assertThat(coordinator.chain.chain()).isEqualTo(before).isEqualTo(first.chain.chain()).isEqualTo(second.chain.chain());
        assertThat(coordinator.properties.history("IMV001")).isEqualTo(history);
        assertThat(coordinator.properties.list().getFirst().proprietario()).isEqualTo("Ana");
        assertThat(coordinator.properties.list().getFirst().endereco()).isEqualTo("Rua São José");
        assertThat(Files.readString(coordinator.storage.file())).contains("João Santos", "São José");
    }

    @ParameterizedTest @ValueSource(strings = {"", " ", "not json", "{}", "[]", "{\"chain\":[]}"})
    void invalidExistingFileNeverFallsBackToGenesis(String content) throws Exception {
        var file = first.storage.file(); first.close(); Files.writeString(file, content); first = new Node("REP1", NodeProperties.Role.REPLICA);
        assertThat(first.storage.valid()).isFalse();
        assertThatThrownBy(first.chain::chain).isInstanceOf(ApiException.class);
        assertThat(Files.readString(file)).isEqualTo(content);
    }

    @Test void missingSnapshotWithExistingMarkerIsNotFirstStartup() throws Exception {
        var file = coordinator.storage.file(); coordinator.close(); Files.delete(file);
        coordinator = new Node("COORD", NodeProperties.Role.COORDENADOR);
        assertThat(coordinator.storage.valid()).isFalse(); assertThat(Files.exists(file)).isFalse();
        assertThatThrownBy(() -> coordinator.majority.register(request("IMV001"))).isInstanceOf(ApiException.class);
    }

    @Test void foreignNodeVolumeIsRejected() throws Exception {
        var settings = new NodeProperties("OTHER", NodeProperties.Role.REPLICA, c, List.of(a,b), first.settings.storageDirectory(), "COORD");
        first.close();
        try (var foreign = new NodeStorage(settings, mapper, first.reconstructor, first.genesis)) { assertThat(foreign.valid()).isFalse(); }
    }

    @Test void simultaneousUseOfTheSameVolumeIsRejected() throws Exception {
        try (var duplicate = new NodeStorage(first.settings, mapper, first.reconstructor, first.genesis)) { assertThat(duplicate.valid()).isFalse(); }
        assertThat(first.storage.valid()).isTrue();
    }

    @Test void structuralTamperingIsDetectedAndRecoverableWithoutDeletingEvidence() throws Exception {
        coordinator.majority.register(request("IMV001"));
        var file = first.storage.file(); first.close();
        var json = mapper.readTree(Files.readAllBytes(file));
        ((com.fasterxml.jackson.databind.node.ObjectNode) json.path("chain").get(1).path("data")).put("proprietario", "Adulterado");
        var corrupt = mapper.writeValueAsBytes(json); Files.write(file, corrupt); first = new Node("REP1", NodeProperties.Role.REPLICA);
        assertThat(first.storage.valid()).isFalse(); assertThatThrownBy(first.properties::list).isInstanceOf(ApiException.class);
        first.recovery.tick();
        assertThat(first.storage.valid()).isTrue(); assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
        try (var files = Files.list(file.getParent())) {
            var evidence = files.filter(path -> path.getFileName().toString().startsWith("state.corrupt.")).findFirst().orElseThrow();
            assertThat(Files.readAllBytes(evidence)).isEqualTo(corrupt);
        }
    }

    @Test void semanticallyInvalidButStructurallyValidStoredChainIsBlocked() throws Exception {
        var raw = first.storage.snapshot(); var data = mapper.readTree("{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"ABSENT\",\"proprietarioAnterior\":\"A\",\"novoProprietario\":\"B\"}");
        var block = first.chain.createCandidate(data); var chain = List.of(raw.chain().getFirst(), block);
        assertThat(first.validator.validate(chain).valid()).isTrue();
        var proposal = new BlockProposal(block.hash(), coordinator.store.epoch(), block);
        var invalid = new NodeSnapshot(1, raw.nodeId(), raw.role(), raw.storageEpoch(), true, coordinator.store.epoch(), chain,
                List.of(new StoredProposal(proposal, ProposalState.CONFIRMED, false, List.of(), List.of())));
        var file = first.storage.file(); first.close(); Files.write(file, mapper.writeValueAsBytes(invalid)); first = new Node("REP1", NodeProperties.Role.REPLICA);
        assertThat(first.storage.valid()).isFalse(); assertThatThrownBy(first.chain::chain).isInstanceOf(ApiException.class);
        assertThat(first.storage.problem()).contains("PropertyDomainException");
    }

    @Test void preparedAckIsDurableInvisibleAndIdempotentAfterRestart() throws Exception {
        var proposal = candidate(); coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        var epoch = first.store.epoch(); restartFirst(); offline.add(c);
        assertThat(first.protocol.prepare(proposal).state()).isEqualTo(ProposalState.PREPARED);
        assertThat(first.store.epoch()).isEqualTo(epoch); assertThat(first.properties.list()).isEmpty();
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test void interruptedPreparedCoordinatorRecoversThroughDurableCancellation() throws Exception {
        var proposal = candidate(); coordinator.store.prepare(proposal); coordinator.store.contact(proposal.proposalId(), a); first.protocol.prepare(proposal);
        restartCoordinator(); coordinator.recovery.tick();
        assertThat(coordinator.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(first.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        coordinator.majority.register(request("NEXT"));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void irrevocableDecisionSurvivesRestartBeforeOrAfterRemoteConfirmation(boolean confirmedRemotely) throws Exception {
        var proposal = candidate(); coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        coordinator.store.decideCommit(proposal.proposalId(), List.of(new ProposalStatus.Vote("REP1", first.store.epoch(), a.toString())));
        if (confirmedRemotely) { first.protocol.confirm(proposal); }
        restartCoordinator(); restartFirst();
        assertThatThrownBy(() -> coordinator.store.cancel(proposal, false)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> coordinator.majority.register(request("OTHER"))).isInstanceOf(ApiException.class);
        coordinator.recovery.tick();
        assertThat(coordinator.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(coordinator.chain.chain()).isEqualTo(first.chain.chain()).hasSize(2);
    }

    @Test void cancellationTargetsAndPendingFlagSurviveRestart() throws Exception {
        var proposal = candidate(); coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        coordinator.store.cancel(proposal, true, List.of(a)); restartCoordinator(); offline.add(a);
        coordinator.recovery.tick(); assertThat(coordinator.store.status(proposal.proposalId()).resolutionRequired()).isTrue();
        offline.clear(); coordinator.recovery.tick();
        assertThat(coordinator.store.status(proposal.proposalId()).resolutionRequired()).isFalse();
        assertThat(first.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
    }

    @Test void outdatedReplicaCatchesUpAndThenSuppliesTheOnlyRemoteVote() throws Exception {
        offline.add(a); coordinator.majority.register(request("IMV001")); coordinator.majority.transfer(new TransferPropertyRequest("IMV001", "João"));
        assertThat(first.chain.size()).isEqualTo(1); restartFirst(); offline.clear(); first.recovery.tick();
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
        offline.add(b); coordinator.majority.register(request("NEXT"));
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).hasSize(4);
    }

    @Test void unavailableCoordinatorDefersRecoveryAndReturnRestoresIt() {
        offline.add(a); coordinator.majority.register(request("IMV001")); offline.clear(); offline.add(c);
        first.recovery.tick(); assertThat(first.chain.size()).isEqualTo(1);
        offline.clear(); first.recovery.tick(); assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
    }

    @Test void smallerCoordinatorChainNeverReplacesAnAdvancedReplica() {
        var proposal = candidate(); coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        coordinator.store.decideCommit(proposal.proposalId(), List.of(new ProposalStatus.Vote("REP1", first.store.epoch(), a.toString()))); first.protocol.confirm(proposal);
        var before = first.chain.chain(); first.recovery.tick();
        assertThat(first.chain.chain()).isEqualTo(before).hasSize(2); assertThat(first.store.state()).isEqualTo("DIVERGENTE");
        coordinator.recovery.tick(); first.recovery.tick(); assertThat(coordinator.chain.chain()).isEqualTo(before);
    }

    @Test void conflictingOrInvalidRemoteChainCannotBeInstalled() throws Exception {
        coordinator.majority.register(request("IMV001"));
        var remote = coordinator.store.recoverySnapshot(); var before = first.chain.chain();
        var block = remote.chain().get(1);
        var wrong = new Block(block.index(), block.timestamp(), block.data(), block.previousHash(), "f".repeat(64));
        var invalid = new RecoverySnapshot(remote.nodeId(), remote.role(), remote.storageEpoch(), remote.processEpoch(), true, true,
                remote.coordinatorEpoch(), List.of(remote.chain().getFirst(), wrong), List.of());
        assertThatThrownBy(() -> first.store.installRecovered(invalid, first.store.revision())).isInstanceOf(RuntimeException.class);
        var data = mapper.readTree("{\"operacao\":\"CADASTRO\",\"imovelId\":\"OTHER\",\"endereco\":\"Rua A\",\"proprietario\":\"Ana\"}");
        var changed = new Block(1, block.timestamp(), data, block.previousHash(), first.hashes.generate(1, block.timestamp(), data, block.previousHash()));
        var conflict = new RecoverySnapshot(remote.nodeId(), remote.role(), remote.storageEpoch(), remote.processEpoch(), true, true,
                remote.coordinatorEpoch(), List.of(remote.chain().getFirst(), changed), List.of());
        assertThatThrownBy(() -> first.store.installRecovered(conflict, first.store.revision())).isInstanceOf(ApiException.class);
        assertThat(first.chain.chain()).isEqualTo(before);
    }

    @Test void localWriteDuringDownloadInvalidatesTheFetchedRevision() {
        long revision = first.store.revision(); var remote = coordinator.store.recoverySnapshot();
        var proposal = candidate(); coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        assertThat(first.store.installRecovered(remote, revision)).isFalse();
        assertThat(first.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.PREPARED);
    }

    @Test @Timeout(5) void recoveryNetworkCallDoesNotHoldLocalMonitors() {
        doAnswer(call -> {
            try (var executor = Executors.newSingleThreadExecutor()) {
                assertThat(executor.submit(() -> first.store.recoverySnapshot()).get(1, TimeUnit.SECONDS)).isNotNull();
            }
            return coordinator.store.recoverySnapshot();
        }).when(peers).recovery(c);
        first.recovery.tick(); assertThat(first.store.state()).isEqualTo("VALIDA");
    }

    @Test void freshCoordinatorCannotBootstrapOverExistingReplicaHistory() throws Exception {
        coordinator.majority.register(request("IMV001"));
        var oldPath = coordinator.settings.storageDirectory(); coordinator.close();
        coordinator = new Node("COORD", NodeProperties.Role.COORDENADOR, oldPath.resolveSibling("new-coord"));
        coordinator.recovery.tick(); assertThat(coordinator.store.activated()).isFalse();
        assertThatThrownBy(() -> coordinator.majority.register(request("NEXT"))).isInstanceOf(ApiException.class);
        first.recovery.tick(); assertThat(first.chain.size()).isEqualTo(2);
    }

    @Test void initialBootstrapRequiresTwoDistinctFreshReplicas() throws Exception {
        coordinator.close(); coordinator = new Node("COORD", NodeProperties.Role.COORDENADOR, directory.resolve("fresh"));
        offline.add(b); coordinator.recovery.tick(); assertThat(coordinator.store.activated()).isFalse();
        offline.clear(); coordinator.recovery.tick(); assertThat(coordinator.store.activated()).isTrue();
        coordinator.majority.register(request("IMV001"));
    }

    @Test void replacementReplicaCanReprepareAnIrrevocableDecisionUsingANewDurableEpoch() throws Exception {
        var proposal = candidate(); coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        var oldEpoch = first.store.epoch();
        coordinator.store.decideCommit(proposal.proposalId(), List.of(new ProposalStatus.Vote("REP1", oldEpoch, a.toString())));
        first.close(); first = new Node("REP1", NodeProperties.Role.REPLICA, directory.resolve("replacement"));
        assertThat(first.store.epoch()).isNotEqualTo(oldEpoch);
        first.recovery.tick(); // Novo preparo durável; ainda não pode utilizar o voto da encarnação antiga.
        assertThat(first.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.PREPARED);
        coordinator.recovery.tick();
        assertThat(coordinator.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(coordinator.chain.chain()).isEqualTo(first.chain.chain());
    }

    @Test void malformedRemoteMetadataDoesNotQuarantineAValidLocalChain() {
        var remote = coordinator.store.recoverySnapshot();
        var proposal = candidate();
        var fake = new StoredProposal(proposal, ProposalState.CONFIRMED, false, List.of(), List.of());
        var broken = new RecoverySnapshot(remote.nodeId(), remote.role(), remote.storageEpoch(), remote.processEpoch(), true, true,
                remote.coordinatorEpoch(), remote.chain(), List.of(fake));
        assertThatThrownBy(() -> first.store.installRecovered(broken, first.store.revision())).isInstanceOf(RuntimeException.class);
        assertThat(first.storage.valid()).isTrue(); assertThat(first.chain.size()).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(strings = {"PREPARED", "COMMIT_DECIDED", "CONFIRMED"})
    void writeFailureNeverReturnsSuccessAndAtomicSnapshotRemainsRecoverable(String state) throws Exception {
        coordinator.storage.failState = state;
        var before = Files.readAllBytes(coordinator.storage.file());
        assertThatThrownBy(() -> coordinator.majority.register(request("IMV001"))).isInstanceOf(ApiException.class);
        assertThat(coordinator.storage.valid()).isFalse();
        if (state.equals("PREPARED")) { assertThat(Files.readAllBytes(coordinator.storage.file())).isEqualTo(before); }
        restartCoordinator(); coordinator.recovery.tick();
        assertThat(coordinator.storage.valid()).isTrue();
        assertThat(coordinator.chain.validate().valid()).isTrue();
        assertThat(coordinator.chain.size()).isEqualTo(state.equals("CONFIRMED") ? 2 : 1);
    }

    @Test void failureOfAtomicReplacementIsExplicitAndDoesNotOverwriteTheOldFile() throws Exception {
        coordinator.storage.failAtomic = true; var before = Files.readAllBytes(coordinator.storage.file());
        assertThatThrownBy(() -> coordinator.majority.register(request("IMV001"))).isInstanceOf(ApiException.class);
        assertThat(Files.readAllBytes(coordinator.storage.file())).isEqualTo(before);
    }

    @Test void replicaWriteFailureCannotProduceAPreparedVoteOrFalseSuccess() throws Exception {
        first.storage.failState = "PREPARED"; offline.add(b);
        assertThatThrownBy(() -> coordinator.majority.register(request("IMV001"))).isInstanceOf(ApiException.class);
        assertThat(coordinator.chain.size()).isEqualTo(1); assertThat(first.storage.valid()).isFalse();
        restartFirst(); coordinator.recovery.tick();
        coordinator.majority.register(request("NEXT"));
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).hasSize(2);
    }

    @Test void replicaCannotAcknowledgeAConfirmedBlockUntilItsSnapshotIsDurable() throws Exception {
        first.storage.failState = "CONFIRMED"; offline.add(b);
        var failure = catchThrowable(() -> coordinator.majority.register(request("IMV001")));
        assertThat(failure).isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("RESULTADO_INCERTO"));
        assertThat(coordinator.chain.size()).isEqualTo(1);
        restartFirst(); coordinator.recovery.tick();
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).hasSize(2);
    }

    @Test void ambiguousFailureAfterAtomicReplacementIsQuarantinedAndRecoveredFromDisk() throws Exception {
        coordinator.storage.afterMove = true;
        assertThatThrownBy(() -> coordinator.majority.register(request("IMV001"))).isInstanceOf(ApiException.class);
        assertThat(coordinator.storage.valid()).isFalse();
        restartCoordinator();
        assertThat(coordinator.store.pendingIds()).hasSize(1);
        coordinator.recovery.tick();
        assertThat(coordinator.store.pendingIds()).isEmpty(); assertThat(coordinator.chain.size()).isEqualTo(1);
        coordinator.majority.register(request("NEXT"));
    }

    final class Node implements AutoCloseable {
        final NodeProperties settings;
        final HashGenerator hashes = new HashGenerator();
        final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
        final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);
        final PropertyStateReconstructor reconstructor = new PropertyStateReconstructor(validator);
        final FaultStorage storage; final BlockchainService chain; final PropertyService properties;
        final ProposalStore store; final MajorityCoordinator majority; final ReplicaProtocol protocol; final NodeRecovery recovery;
        Node(String id, NodeProperties.Role role) { this(id, role, directory.resolve(id)); }
        Node(String id, NodeProperties.Role role, Path path) {
            settings = new NodeProperties(id, role, c, List.of(a,b), path, "COORD");
            storage = new FaultStorage(settings, mapper, reconstructor, genesis);
            chain = new BlockchainService(hashes, genesis, validator, storage); properties = new PropertyService(chain, reconstructor);
            store = new ProposalStore(settings, chain, properties, reconstructor); majority = new MajorityCoordinator(settings, store, properties, peers);
            protocol = new ReplicaProtocol(settings, store, peers); recovery = new NodeRecovery(settings, store, peers, majority, protocol);
        }
        public void close() throws IOException { storage.close(); }
    }
    static class FaultStorage extends NodeStorage {
        String failState; boolean failAtomic; boolean afterMove;
        FaultStorage(NodeProperties node, ObjectMapper mapper, PropertyStateReconstructor reconstructor, GenesisBlockFactory genesis) { super(node,mapper,reconstructor,genesis); }
        @Override protected void atomicWrite(Path path, byte[] bytes) throws IOException {
            if (failAtomic) { throw new AtomicMoveNotSupportedException(path.toString(), path.toString(), "Simulada"); }
            if (failState != null && new String(bytes, java.nio.charset.StandardCharsets.UTF_8).contains("\"state\":\""+failState+"\"")) {
                throw new IOException("Falha de disco simulada");
            }
            super.atomicWrite(path,bytes);
            if (afterMove) { throw new IOException("Falha simulada após a substituição do arquivo"); }
        }
    }
}
