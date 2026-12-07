package br.edu.ifce.registroimoveis.blockchain.communication;

import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.core.*;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class NodePeerClientTests {
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    final HashGenerator hashes = new HashGenerator();
    final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
    final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);
    final BlockchainService blockchain = new BlockchainService(hashes, genesis, validator);
    final PropertyStateReconstructor reconstructor = new PropertyStateReconstructor(validator);
    final java.util.concurrent.ExecutorService executor = Executors.newCachedThreadPool();
    HttpServer server;
    URI base;
    volatile int status = 200;
    volatile String body = "{}";
    volatile long delay;
    volatile boolean delayBody;
    NodePeerClient client;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try {
                if (!delayBody) { Thread.sleep(delay); }
                var bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                if (delayBody) { Thread.sleep(delay); }
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        client = new NodePeerClient(new NodeHttpProperties(Duration.ofSeconds(1), Duration.ofSeconds(2)), mapper, reconstructor);
    }

    @AfterEach
    void close() { server.stop(0); executor.shutdownNow(); }

    @Test
    void readsAvailabilityAndTypedNodeIdentificationOverHttp() {
        body = "{\"status\":\"UP\"}";
        assertThat(client.available(base)).isTrue();
        body = "{\"nodeId\":\"BLOCKCHAIN-02\",\"role\":\"REPLICA\"}";
        assertThat(client.info(base).nodeId()).isEqualTo("BLOCKCHAIN-02");
        assertThat(client.info(base).role().name()).isEqualTo("REPLICA");
    }

    @Test
    void deserializesAndValidatesBlocksIncludingInstantAndPortugueseData() throws Exception {
        var properties = new PropertyService(blockchain, reconstructor);
        properties.registerLocal(new RegisterPropertyRequest("IMV001", "Rua A", "João"));
        body = mapper.writeValueAsString(blockchain.chain());
        var restored = client.chain(base);
        assertThat(restored).isEqualTo(blockchain.chain());
        assertThat(validator.validate(restored).valid()).isTrue();
        assertThatThrownBy(restored::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void invalidHttpJsonAndMissingIdentificationAreRejected() {
        status = 302;
        assertThat(client.available(base)).isFalse();
        assertThatThrownBy(() -> client.info(base)).isInstanceOf(ApiException.class);
        status = 200;
        body = "não é JSON";
        assertThatThrownBy(() -> client.chain(base)).isInstanceOf(ApiException.class);
        body = "{}";
        assertThatThrownBy(() -> client.info(base)).isInstanceOf(ApiException.class);
        body = "[]";
        assertThatThrownBy(() -> client.chain(base)).isInstanceOf(PropertyDomainException.class);
    }

    @Test
    void remoteIntegrityFailureIsNotClassifiedAsMereUnavailability() {
        status = 500;
        body = "{\"codigo\":\"INTEGRIDADE_INVALIDA\",\"mensagem\":\"detalhe técnico\"}";
        assertThatThrownBy(() -> client.chain(base)).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.status()).isEqualTo(500);
            assertThat(error.code()).isEqualTo("INTEGRIDADE_INVALIDA");
        });
    }

    @Test
    void connectionFailureIsReportedWithoutLeakingNetworkDetails() {
        server.stop(0);
        assertThat(client.available(base)).isFalse();
        assertThatThrownBy(() -> client.info(base)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status()).isEqualTo(503));
    }

    @Test
    void headerTimeoutIsBounded() {
        delay = 1500;
        client = new NodePeerClient(new NodeHttpProperties(Duration.ofMillis(200), Duration.ofMillis(200)), mapper, reconstructor);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThat(client.available(base)).isFalse());
    }

    @Test
    void slowResponseBodyAlsoObeysTheReadTimeout() {
        body = "{\"status\":\"UP\"}";
        delay = 1500;
        delayBody = true;
        client = new NodePeerClient(new NodeHttpProperties(Duration.ofMillis(200), Duration.ofMillis(200)), mapper, reconstructor);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThat(client.available(base)).isFalse());
    }

    @Test
    void futureProposalContractRoundTripsWithoutAppending() throws Exception {
        var candidate = blockchain.createCandidate(mapper.readTree("{\"teste\":true}"));
        var restored = mapper.readValue(mapper.writeValueAsBytes(new BlockProposal(candidate)), BlockProposal.class);
        assertThat(restored.block()).isEqualTo(candidate);
        assertThat(blockchain.size()).isEqualTo(1);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void prepareTimeoutPreservesCauseAndLogsOnlyCommunicationMetadata(CapturedOutput output) throws Exception {
        delay = 1500;
        client = new NodePeerClient(new NodeHttpProperties(Duration.ofMillis(200), Duration.ofMillis(200)), mapper, reconstructor);
        var candidate = blockchain.createCandidate(mapper.readTree("{\"proprietario\":\"ProprietarioPrivado\"}"));
        var proposal = new BlockProposal(candidate.hash(), java.util.UUID.randomUUID().toString(), candidate);
        assertThatThrownBy(() -> client.prepare(base, proposal)).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.code()).isEqualTo("RESULTADO_REMOTO_INCERTO");
            assertThat(error.getCause()).isInstanceOf(org.springframework.web.client.RestClientException.class);
            assertThat(error.proposalId()).isEqualTo(candidate.hash());
        });
        assertThat(output.getOut()).contains(base.toString(), "etapa=preparo", candidate.hash(), "HttpTimeoutException")
                .doesNotContain("ProprietarioPrivado");
    }

    @Test
    void refusedPreparationConnectionIsDefinitiveAndRetainsOriginalCause() throws Exception {
        server.stop(0);
        var candidate = blockchain.createCandidate(mapper.readTree("{\"teste\":true}"));
        var proposal = new BlockProposal(candidate.hash(), java.util.UUID.randomUUID().toString(), candidate);
        assertThatThrownBy(() -> client.prepare(base, proposal)).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.code()).isEqualTo("FALHA_DE_CONEXAO");
            assertThat(error.getCause()).isInstanceOf(org.springframework.web.client.RestClientException.class);
        });
    }
}
