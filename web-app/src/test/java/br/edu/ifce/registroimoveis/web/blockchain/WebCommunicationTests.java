package br.edu.ifce.registroimoveis.web.blockchain;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WebCommunicationTests {
    @Test void validationFailurePreservesStructuredBlockDetailsWithoutFallingBack() throws Exception {
        coordinator.reply("GET", "/api/blockchain/validate", 500, "{\"codigo\":\"INTEGRIDADE_INVALIDA\",\"mensagem\":\"interno\",\"validacao\":{\"valid\":false,\"blockIndex\":2,\"message\":\"Hash inválido no bloco.\"}}");
        mvc.perform(get("/api/blockchain/validate")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.validacao.blockIndex").value(2)).andExpect(jsonPath("$.validacao.message").value("Hash inválido no bloco."));
        assertThat(replica1.count("GET", "/api/blockchain/validate")).isZero();
    }

    @Test void optionalNodeStateDoesNotTurnAHealthFailureIntoAvailability() throws Exception {
        coordinator.reply("GET", "/internal/status", 200, "{\"nodeId\":\"BLOCKCHAIN-01\",\"role\":\"COORDENADOR\",\"state\":\"INTEGRIDADE_COMPROMETIDA\"}");
        coordinator.reply("GET", "/actuator/health", 503, "{}");
        mvc.perform(get("/api/nodes")).andExpect(status().isOk()).andExpect(jsonPath("$[0].disponivel").value(false))
                .andExpect(jsonPath("$[0].estado").value("INTEGRIDADE_COMPROMETIDA"));
    }

    @Test void unknownOrMissingInternalStateIsNotPresentedAsHealthy() throws Exception {
        coordinator.reply("GET", "/internal/status", 200, "{\"nodeId\":\"BLOCKCHAIN-01\",\"role\":\"COORDENADOR\",\"state\":\"<script>arbitrário</script>\"}");
        coordinator.reply("GET", "/actuator/health", 200, "{\"status\":\"UP\"}");
        coordinator.reply("GET", "/api/node-info", 200, "{\"nodeId\":\"BLOCKCHAIN-01\",\"role\":\"COORDENADOR\"}");
        mvc.perform(get("/api/nodes")).andExpect(status().isOk()).andExpect(jsonPath("$[0].disponivel").value(true))
                .andExpect(jsonPath("$[0].estado").value("NAO_INFORMADO"));
    }
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    TestHttpNode coordinator;
    TestHttpNode replica1;
    TestHttpNode replica2;
    BlockchainGateway gateway;
    MockMvc mvc;
    static final String REGISTER = "{\"imovelId\":\"IMV001\",\"endereco\":\"Rua A\",\"proprietario\":\"Maria\"}";
    static final String HISTORY = "[{\"imovelId\":\"IMV001\",\"operacao\":\"CADASTRO\",\"proprietarioAnterior\":null,\"proprietarioResultante\":\"Maria\",\"dataHora\":\"2026-01-01T00:00:00Z\",\"indiceBloco\":1,\"hashBloco\":\"" + "0".repeat(64) + "\"}]";

    @BeforeEach
    void setup() throws Exception {
        coordinator = new TestHttpNode(); replica1 = new TestHttpNode(); replica2 = new TestHttpNode();
        configure(Duration.ofSeconds(2));
    }

    void configure(Duration readTimeout) {
        var settings = new BlockchainProperties(coordinator.url(), List.of(replica1.url(), replica2.url()),
                "BLOCKCHAIN-01", List.of("BLOCKCHAIN-02", "BLOCKCHAIN-03"), Duration.ofMillis(300), readTimeout);
        gateway = new BlockchainGateway(settings, new NodeHttpClient(settings, mapper));
        mvc = MockMvcBuilders.standaloneSetup(new BlockchainApiController(gateway)).setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
    }

    @AfterEach
    void close() { coordinator.close(); replica1.close(); replica2.close(); }

    @Test
    void queriesPreferCoordinatorWithoutContactingReplicas() throws Exception {
        coordinator.reply("GET", "/api/properties", 200, "[]");
        mvc.perform(get("/api/properties")).andExpect(status().isOk()).andExpect(content().json("[]"))
                .andExpect(header().string("X-Blockchain-Node", "BLOCKCHAIN-01"));
        assertThat(coordinator.count("GET", "/api/properties")).isEqualTo(1);
        assertThat(replica1.count("GET", "/api/properties")).isZero();
        assertThat(replica2.count("GET", "/api/properties")).isZero();
    }

    @Test
    void readsFallBackInConfiguredOrder() throws Exception {
        replica1.reply("GET", "/api/properties", 200, "[]");
        mvc.perform(get("/api/properties")).andExpect(status().isOk());
        assertThat(coordinator.count("GET", "/api/properties")).isEqualTo(1);
        assertThat(replica1.count("GET", "/api/properties")).isEqualTo(1);
        assertThat(replica2.count("GET", "/api/properties")).isZero();
        replica1.reply("GET", "/api/properties", 503, "{}");
        replica2.reply("GET", "/api/properties", 200, "[]");
        mvc.perform(get("/api/properties")).andExpect(status().isOk());
        assertThat(replica2.count("GET", "/api/properties")).isEqualTo(1);
    }

    @Test
    void unavailableNodesReturn503InsteadOfAnEmptySuccessfulList() throws Exception {
        mvc.perform(get("/api/properties")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.codigo").value("NOS_INDISPONIVEIS"));
    }

    @Test
    void coordinator404IsAuthoritativeButReplica404IsNot() throws Exception {
        String path = "/api/properties/IMV001/history";
        String missing = "{\"codigo\":\"IMOVEL_NAO_ENCONTRADO\",\"mensagem\":\"Ausente\"}";
        coordinator.reply("GET", path, 404, missing);
        mvc.perform(get(path)).andExpect(status().isNotFound()).andExpect(jsonPath("$.codigo").value("IMOVEL_NAO_ENCONTRADO"));
        assertThat(replica1.count("GET", path)).isZero();
        coordinator.reply("GET", path, 503, "{}");
        replica1.reply("GET", path, 404, missing);
        replica2.reply("GET", path, 200, HISTORY);
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$[0].proprietarioResultante").value("Maria"));
        replica2.reply("GET", path, 404, missing);
        mvc.perform(get(path)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value("CONSULTA_INCONCLUSIVA"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"INTEGRIDADE_INVALIDA", "OPERACAO_INCONSISTENTE", "ERRO_INTERNO"})
    void remote500IsNeverMaskedByASuccessfulReplica(String code) throws Exception {
        coordinator.reply("GET", "/api/properties", 500, "{\"codigo\":\"" + code + "\",\"mensagem\":\"detalhe-secreto\"}");
        replica1.reply("GET", "/api/properties", 200, "[]");
        var result = mvc.perform(get("/api/properties")).andExpect(status().isInternalServerError()).andReturn().getResponse().getContentAsString();
        assertThat(result).doesNotContain("detalhe-secreto");
        assertThat(replica1.count("GET", "/api/properties")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"não é JSON", "{}", "null", "[{\"imovelId\":\"sem-outros-campos\"}]"})
    void malformedSuccessfulResponsesAreTreatedAsCommunicationFailures(String body) throws Exception {
        coordinator.reply("GET", "/api/properties", 200, body);
        replica1.reply("GET", "/api/properties", 200, "[]");
        mvc.perform(get("/api/properties")).andExpect(status().isOk()).andExpect(content().json("[]"));
        assertThat(replica1.count("GET", "/api/properties")).isEqualTo(1);
    }

    @Test
    void timeoutFallsBackToTheNextNode() throws Exception {
        configure(Duration.ofMillis(300));
        coordinator.delayed("GET", "/api/properties", 200, "[]", 1500);
        replica1.reply("GET", "/api/properties", 200, "[]");
        mvc.perform(get("/api/properties")).andExpect(status().isOk());
        assertThat(coordinator.count("GET", "/api/properties")).isEqualTo(1);
        assertThat(replica1.count("GET", "/api/properties")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7})
    void monitoringReturnsAllThreeNodesForEveryAvailabilityCombination(int mask) throws Exception {
        var nodes = List.of(coordinator, replica1, replica2);
        for (int index = 0; index < 3; index++) {
            if ((mask & (1 << index)) != 0) {
                nodes.get(index).reply("GET", "/actuator/health", 200, "{\"status\":\"UP\"}");
                nodes.get(index).reply("GET", "/api/node-info", 200, "{\"nodeId\":\"BLOCKCHAIN-0" + (index + 1)
                        + "\",\"role\":\"" + (index == 0 ? "COORDENADOR" : "REPLICA") + "\"}");
            }
        }
        var response = mvc.perform(get("/api/nodes")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andReturn().getResponse().getContentAsByteArray();
        var body = mapper.readTree(response);
        for (int index = 0; index < 3; index++) {
            assertThat(body.get(index).path("disponivel").booleanValue()).isEqualTo((mask & (1 << index)) != 0);
            assertThat(body.get(index).path("nodeId").asText()).isEqualTo("BLOCKCHAIN-0" + (index + 1));
        }
    }

    @Test
    void monitoringAvailabilityDoesNotClaimChainIntegrityOrFreshness() throws Exception {
        coordinator.reply("GET", "/actuator/health", 200, "{\"status\":\"UP\"}");
        coordinator.reply("GET", "/api/node-info", 200, "{\"nodeId\":\"BLOCKCHAIN-01\",\"role\":\"COORDENADOR\"}");
        coordinator.reply("GET", "/api/blockchain", 500, "{\"codigo\":\"INTEGRIDADE_INVALIDA\"}");
        mvc.perform(get("/api/nodes")).andExpect(status().isOk()).andExpect(jsonPath("$[0].disponivel").value(true));
        assertThat(coordinator.count("GET", "/api/blockchain")).isZero();
    }

    @Test
    void blockchainAndValidationQueriesPreserveTheirContracts() throws Exception {
        String chain = "[{\"index\":0,\"timestamp\":\"2026-01-01T00:00:00Z\",\"data\":{\"description\":\"Registro de Imóveis com Blockchain\",\"type\":\"GENESIS\"},\"previousHash\":\"" + "0".repeat(64) + "\",\"hash\":\"c9c8fade2a1656a915ddfc2cedaed79696bf6057349a124659c63adbfcdf39c5\"}]";
        coordinator.reply("GET", "/api/blockchain", 200, chain);
        coordinator.reply("GET", "/api/blockchain/validate", 200, "{\"valid\":true,\"blockIndex\":null,\"message\":\"Blockchain válida.\"}");
        mvc.perform(get("/api/blockchain")).andExpect(status().isOk()).andExpect(content().json(chain));
        mvc.perform(get("/api/blockchain/validate")).andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        coordinator.reply("GET", "/api/blockchain/validate", 200, "{\"valid\":false,\"blockIndex\":0,\"message\":\"Inválida\"}");
        mvc.perform(get("/api/blockchain/validate")).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.codigo").value("INTEGRIDADE_INVALIDA"));
        assertThat(replica1.count("GET", "/api/blockchain/validate")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/properties", "/api/properties/IMV001/transfer"})
    void postsOnlyReachCoordinatorAndRemainBlocked(String path) throws Exception {
        coordinator.reply("POST", path, 503, "{\"codigo\":\"CONFIRMACAO_INDISPONIVEL\"}");
        var request = path.endsWith("/transfer") ? "{\"novoProprietario\":\"João\"}" : REGISTER;
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value("CONFIRMACAO_INDISPONIVEL"));
        assertThat(coordinator.count("POST", path)).isEqualTo(1);
        assertThat(replica1.count("POST", path)).isZero();
        assertThat(replica2.count("POST", path)).isZero();
    }

    @Test
    void postTimeoutNeverRetriesOrFallsBack() throws Exception {
        configure(Duration.ofMillis(300));
        coordinator.reply("GET", "/api/properties", 200, "[]");
        gateway.properties();
        coordinator.delayed("POST", "/api/properties", 503, "{}", 1500);
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(REGISTER))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value("ESCRITA_INCONCLUSIVA"));
        assertThat(coordinator.count("POST", "/api/properties")).isEqualTo(1);
        assertThat(replica1.count("POST", "/api/properties")).isZero();
        assertThat(replica2.count("POST", "/api/properties")).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 307, 308})
    void postRedirectsAreNeverFollowed(int redirect) throws Exception {
        coordinator.redirect = replica1.url() + "/api/properties";
        coordinator.reply("POST", "/api/properties", redirect, "{}");
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(REGISTER)).andExpect(status().isServiceUnavailable());
        assertThat(coordinator.count("POST", "/api/properties")).isEqualTo(1);
        assertThat(replica1.count("POST", "/api/properties")).isZero();
        assertThat(replica1.count("GET", "/api/properties")).isZero();
    }

    @Test
    void unexpectedPostSuccessCannotBecomeAFictitiousConfirmation() throws Exception {
        coordinator.reply("POST", "/api/properties", 201, "{\"confirmado\":true}");
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(REGISTER))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value("RESULTADO_INCERTO"));
    }

    @Test
    void invalidRequestBodyDoesNotReachAnyNode() throws Exception {
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("DADOS_INVALIDOS"));
        assertThat(coordinator.count("POST", "/api/properties")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/properties", "/api/properties/IMV001/transfer"})
    void confirmedWritesPropagateStatusBlockIndexAndHash(String path) throws Exception {
        var hash = "a".repeat(64);
        var body = "{\"propostaId\":\"" + hash + "\",\"bloco\":{\"index\":1,\"hash\":\"" + hash + "\"},\"imovel\":{\"imovelId\":\"IMV001\"}}";
        int expected = path.endsWith("/transfer") ? 200 : 201;
        coordinator.reply("POST", path, expected, body);
        var input = expected == 200 ? "{\"novoProprietario\":\"João\"}" : REGISTER;
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().is(expected)).andExpect(jsonPath("$.bloco.index").value(1)).andExpect(jsonPath("$.bloco.hash").value(hash));
        assertThat(coordinator.count("POST", path)).isEqualTo(1);
        assertThat(replica1.count("POST", path)).isZero();
        assertThat(replica2.count("POST", path)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SEM_MAIORIA", "RESULTADO_INCERTO", "OPERACAO_PENDENTE", "CANCELAMENTO_PENDENTE"})
    void majorityFailuresPreserveTheirSpecificCodeAndProposalId(String code) throws Exception {
        var id = "b".repeat(64);
        coordinator.reply("POST", "/api/properties", 503, "{\"codigo\":\"" + code + "\",\"propostaId\":\"" + id + "\"}");
        var response = mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(REGISTER))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value(code));
        if (!code.equals("SEM_MAIORIA")) { response.andExpect(jsonPath("$.propostaId").value(id)); }
        assertThat(replica1.count("POST", "/api/properties")).isZero();
    }

    @Test
    void internalReplicationEndpointsAreNotProxiedByTheWebApi() throws Exception {
        mvc.perform(post("/internal/proposals").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        assertThat(coordinator.count("POST", "/internal/proposals")).isZero();
    }

    @Test
    void writesCanUseALongerTimeoutThanReadQueries() throws Exception {
        var settings = new BlockchainProperties(coordinator.url(), List.of(replica1.url(), replica2.url()),
                "BLOCKCHAIN-01", List.of("BLOCKCHAIN-02", "BLOCKCHAIN-03"), Duration.ofMillis(300), Duration.ofMillis(200), Duration.ofSeconds(2));
        var client = new NodeHttpClient(settings, mapper);
        var hash = "c".repeat(64);
        coordinator.delayed("POST", "/api/properties", 201,
                "{\"propostaId\":\"" + hash + "\",\"bloco\":{\"index\":1,\"hash\":\"" + hash + "\"}}", 600);
        assertThat(client.post(coordinator.url().resolve("/api/properties"), new BlockchainGateway.RegistrationInput("IMV001", "Rua A", "Maria")).status()).isEqualTo(201);
        assertThat(coordinator.count("POST", "/api/properties")).isEqualTo(1);
    }
}
