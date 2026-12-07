package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.*;
import br.edu.ifce.registroimoveis.blockchain.communication.*;
import br.edu.ifce.registroimoveis.blockchain.core.*;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ReplicationHttpTests {
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final java.util.concurrent.ExecutorService executor = Executors.newCachedThreadPool();
    HttpNode coordinator;
    HttpNode first;
    HttpNode second;

    @BeforeEach
    void setup() throws Exception {
        coordinator = new HttpNode(); first = new HttpNode(); second = new HttpNode();
        coordinator.initialize("COORD", NodeProperties.Role.COORDENADOR);
        first.initialize("REP-1", NodeProperties.Role.REPLICA);
        second.initialize("REP-2", NodeProperties.Role.REPLICA);
    }

    @AfterEach
    void close() { coordinator.server.stop(0); first.server.stop(0); second.server.stop(0); executor.shutdownNow(); }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void realRestClientRoundTripsPrepareDecisionLookupAndConfirmation() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(coordinator.api).setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON)
                .content("{\"imovelId\":\"IMV001\",\"endereco\":\"Rua A\",\"proprietario\":\"Maria\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.bloco.index").value(1)).andExpect(jsonPath("$.propostaId").isString());
        mvc.perform(post("/api/properties/IMV001/transfer").contentType(MediaType.APPLICATION_JSON).content("{\"novoProprietario\":\"João\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bloco.index").value(2)).andExpect(jsonPath("$.imovel.proprietario").value("João"));
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).isEqualTo(second.chain.chain());
    }

    @Test
    void unknownProposalIsRejectedOverHttpWithoutOccupyingReplica() throws Exception {
        var block = coordinator.properties.prepareRegistration(new RegisterPropertyRequest("UNKNOWN", "Rua A", "Maria"));
        var proposal = new BlockProposal(block.hash(), coordinator.store.epoch(), block);
        var mvc = MockMvcBuilders.standaloneSetup(first.replication).setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
        mvc.perform(post("/internal/proposals").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(proposal)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("CONFLITO_DE_PROPOSTA"));
        assertThatThrownBy(() -> first.store.status(proposal.proposalId())).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status()).isEqualTo(404));
        coordinator.majority.register(new RegisterPropertyRequest("VALID", "Rua São José", "João"));
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
    }

    @Test
    void responseLostAfterPreparationCanBeReconciledOverHttp() {
        first.delayPreparedResponse = true;
        var result = coordinator.majority.register(new RegisterPropertyRequest("IMV001", "Rua A", "Maria"));
        assertThat(first.store.status(result.propostaId()).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
    }

    @Test
    void responseLostAfterConfirmationDoesNotDuplicateTheBlock() {
        first.delayConfirmedResponse = true;
        var result = coordinator.majority.register(new RegisterPropertyRequest("IMV001", "Rua A", "Maria"));
        assertThat(first.chain.size()).isEqualTo(2);
        assertThat(coordinator.majority.resolve(result.propostaId()).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(first.chain.size()).isEqualTo(2);
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void uncertainHttpPreparationRemainsBlockedUntilRemoteCancellationIsResolved() {
        first.delayPreparedResponse = true;
        first.unavailableStatus = true;
        first.unavailableCancellation = true;
        second.rejectPreparation = true;
        var failure = catchThrowable(() -> coordinator.majority.register(new RegisterPropertyRequest("PENDING", "Rua A", "Maria")));
        assertThat(failure).isInstanceOf(ApiException.class);
        var error = (ApiException) failure;
        assertThat(error.code()).isEqualTo("CANCELAMENTO_PENDENTE");
        assertThat(coordinator.store.status(error.proposalId()).resolutionRequired()).isTrue();
        assertThat(coordinator.chain.size()).isEqualTo(1);
        assertThat(first.chain.size()).isEqualTo(1);
        assertThat(first.store.status(error.proposalId()).state()).isEqualTo(ProposalState.PREPARED);
        assertThatThrownBy(() -> coordinator.majority.register(new RegisterPropertyRequest("OTHER", "Rua A", "Maria")))
                .isInstanceOfSatisfying(ApiException.class, blocked -> assertThat(blocked.code()).isEqualTo("OPERACAO_PENDENTE"));
        first.delayPreparedResponse = false;
        first.unavailableStatus = false;
        first.unavailableCancellation = false;
        assertThat(coordinator.majority.resolve(error.proposalId()).resolutionRequired()).isFalse();
        assertThat(first.store.status(error.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        coordinator.majority.register(new RegisterPropertyRequest("OTHER", "Rua A", "José"));
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).hasSize(2);
    }

    @Test
    void directReplicaWritesAndUnpreparedConfirmationsAreRejected() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(first.api, first.replication).setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("FUNCAO_INCOMPATIVEL"));
        var block = coordinator.properties.prepareRegistration(new RegisterPropertyRequest("IMV001", "Rua A", "Maria"));
        var proposal = new BlockProposal(block.hash(), coordinator.store.epoch(), block);
        mvc.perform(post("/internal/proposals/" + block.hash() + "/confirm").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(proposal)))
                .andExpect(status().isNotFound());
        assertThat(first.chain.size()).isEqualTo(1);
    }

    final class HttpNode {
        final HttpServer server;
        final HashGenerator hashes = new HashGenerator();
        final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
        final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);
        final BlockchainService chain = new BlockchainService(hashes, genesis, validator);
        final PropertyStateReconstructor reconstructor = new PropertyStateReconstructor(validator);
        final PropertyService properties = new PropertyService(chain, reconstructor);
        ProposalStore store;
        MajorityCoordinator majority;
        ReplicationController replication;
        BlockchainController api;
        volatile boolean delayPreparedResponse;
        volatile boolean delayConfirmedResponse;
        volatile boolean unavailableStatus;
        volatile boolean unavailableCancellation;
        volatile boolean rejectPreparation;

        HttpNode() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
        }
        URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }

        void initialize(String id, NodeProperties.Role role) {
            var node = new NodeProperties(id, role, coordinator.uri(), List.of(first.uri(), second.uri()), Path.of("data"), "COORD");
            store = new ProposalStore(node, chain, properties, reconstructor);
            var peers = new NodePeerClient(new NodeHttpProperties(Duration.ofSeconds(1), Duration.ofMillis(600)), mapper, reconstructor);
            majority = new MajorityCoordinator(node, store, properties, peers);
            replication = new ReplicationController(new ReplicaProtocol(node, store, peers), store, majority);
            api = new BlockchainController(chain, validator, properties, reconstructor, node, majority);
            server.createContext("/internal/proposals", exchange -> {
                int code = 200;
                Object result;
                boolean delay = false;
                try {
                    var path = exchange.getRequestURI().getPath().substring("/internal/proposals".length());
                    if (exchange.getRequestMethod().equals("GET")) {
                        if (unavailableStatus) { throw new ApiException(503, "INDISPONIVEL", "Consulta temporariamente indisponível."); }
                        result = replication.status(path.substring(1));
                    }
                    else {
                        var proposal = mapper.readValue(exchange.getRequestBody(), BlockProposal.class);
                        if (path.isEmpty() && rejectPreparation) { throw new ApiException(409, "CANDIDATO_INVALIDO", "Réplica rejeita o preparo neste cenário."); }
                        if (path.endsWith("/cancel") && unavailableCancellation) { throw new ApiException(503, "INDISPONIVEL", "Cancelamento temporariamente indisponível."); }
                        if (path.isEmpty()) { result = replication.prepare(proposal); delay = delayPreparedResponse; }
                        else if (path.endsWith("/confirm")) { result = replication.confirm(proposal.proposalId(), proposal); delay = delayConfirmedResponse; }
                        else { result = replication.cancel(proposal.proposalId(), proposal); }
                    }
                } catch (ApiException invalid) { code = invalid.status(); result = new ApiError(invalid.code(), invalid.getMessage()); }
                try {
                    if (delay) { Thread.sleep(1100); }
                    var bytes = mapper.writeValueAsBytes(result);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(code, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                catch (java.io.IOException disconnected) { /* O teste simula a perda da resposta depois do armazenamento. */ }
                finally { exchange.close(); }
            });
            server.start();
        }
    }
}
