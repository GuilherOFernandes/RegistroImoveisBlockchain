package br.edu.ifce.registroimoveis.blockchain.api;

import br.edu.ifce.registroimoveis.blockchain.NodeInfoController;
import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.core.*;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import br.edu.ifce.registroimoveis.blockchain.replication.*;
import br.edu.ifce.registroimoveis.blockchain.communication.NodePeerClient;

class BlockchainControllerTests {
    @Test void validationErrorReportsTheAffectedBlockWithoutChangingTheErrorStatus() throws Exception {
        blockchain.addBlock(blockchain.createCandidate(mapper.readTree("{\"operacao\":\"DESCONHECIDA\"}")));
        mvc.perform(get("/api/blockchain/validate")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.codigo").value("OPERACAO_INCONSISTENTE"))
                .andExpect(jsonPath("$.validacao.blockIndex").value(1)).andExpect(jsonPath("$.validacao.valid").value(false));
    }
    @ParameterizedTest
    @ValueSource(strings = {"A/B", "A\\B", "A B", "A%B", "A?B", "A#B", "ÁBC"})
    void incompatibleRegistrationIdentifierReturnsStandardBadRequest(String id) throws Exception {
        var body = mapper.createObjectNode().put("imovelId", id).put("endereco", "São João").put("proprietario", "José");
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("DADOS_INVALIDOS"));
        assertThat(blockchain.size()).isEqualTo(1);
    }
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final HashGenerator hashes = new HashGenerator();
    final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
    final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);
    final BlockchainService blockchain = new BlockchainService(hashes, genesis, validator);
    final PropertyStateReconstructor reconstructor = new PropertyStateReconstructor(validator);
    final PropertyService properties = new PropertyService(blockchain, reconstructor);
    MockMvc mvc;

    @BeforeEach
    void setup() { mvc = api(blockchain, NodeProperties.Role.COORDENADOR); }

    MockMvc api(BlockchainService source, NodeProperties.Role role) {
        var node = new NodeProperties("NO-TESTE", role, URI.create("http://coordenador:8080"), List.of(), Path.of("data"), "NO-TESTE");
        var store = new ProposalStore(node, blockchain, properties, reconstructor);
        var majority = new MajorityCoordinator(node, store, properties, mock(NodePeerClient.class));
        return MockMvcBuilders.standaloneSetup(new BlockchainController(source, validator, properties, reconstructor, node, majority), new NodeInfoController(node))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
    }

    @Test
    void initialReadEndpointsExposeOnlyGenesisAndEmptyProperties() throws Exception {
        mvc.perform(get("/api/properties")).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get("/api/blockchain")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].hash").value(genesis.create().hash()));
        mvc.perform(get("/api/blockchain/validate")).andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true));
        mvc.perform(get("/api/node-info")).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("COORDENADOR"));
    }

    @Test
    void preparedInternalRecordsAppearInPropertiesHistoryAndChain() throws Exception {
        properties.registerLocal(new RegisterPropertyRequest("IMV001", "Rua A", "Maria"));
        properties.transferLocal(new TransferPropertyRequest("IMV001", "João"));
        mvc.perform(get("/api/properties")).andExpect(status().isOk()).andExpect(jsonPath("$[0].proprietario").value("João"));
        mvc.perform(get("/api/properties/imv001/history")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[1].proprietarioAnterior").value("Maria"));
        var body = mvc.perform(get("/api/blockchain")).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        var restored = mapper.readValue(body, Block[].class);
        assertThat(List.of(restored)).isEqualTo(blockchain.chain());
        assertThat(validator.validate(List.of(restored)).valid()).isTrue();
    }

    @Test
    void missingHistoryReturnsStandardDomainError() throws Exception {
        mvc.perform(get("/api/properties/AUSENTE/history")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.codigo").value("IMOVEL_NAO_ENCONTRADO")).andExpect(jsonPath("$.mensagem").isString());
    }

    @Test
    void coordinatorWithoutReplicaStorageCannotAppendOrReturnSuccess() throws Exception {
        var before = blockchain.chain();
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON)
                .content("{\"imovelId\":\"IMV001\",\"endereco\":\"Rua A\",\"proprietario\":\"Maria\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value("SEM_MAIORIA"));
        assertThat(blockchain.chain()).isEqualTo(before);
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("DADOS_INVALIDOS"));
        assertThat(blockchain.chain()).isEqualTo(before);
    }

    @Test
    void coordinatorValidatesTransferButNeverAppends() throws Exception {
        properties.registerLocal(new RegisterPropertyRequest("IMV001", "Rua A", "Maria"));
        var before = blockchain.chain();
        mvc.perform(post("/api/properties/IMV001/transfer").contentType(MediaType.APPLICATION_JSON).content("{\"novoProprietario\":\"João\"}"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.codigo").value("SEM_MAIORIA"));
        assertThat(blockchain.chain()).isEqualTo(before);
        mvc.perform(post("/api/properties/IMV001/transfer").contentType(MediaType.APPLICATION_JSON).content("{\"novoProprietario\":\"Maria\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("PROPRIETARIO_INALTERADO"));
        assertThat(blockchain.chain()).isEqualTo(before);
    }

    @Test
    void duplicateRegistrationReturnsConflict() throws Exception {
        properties.registerLocal(new RegisterPropertyRequest("IMV001", "Rua A", "Maria"));
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON)
                .content("{\"imovelId\":\"imv001\",\"endereco\":\"Rua A\",\"proprietario\":\"Ana\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("IMOVEL_DUPLICADO"));
        assertThat(blockchain.size()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/properties", "/api/properties/IMV001/transfer"})
    void replicasRejectDirectWrites(String path) throws Exception {
        var replica = api(blockchain, NodeProperties.Role.REPLICA);
        replica.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.codigo").value("FUNCAO_INCOMPATIVEL"));
        assertThat(blockchain.size()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/properties", "/api/properties/IMV001/history", "/api/blockchain", "/api/blockchain/validate"})
    void semanticInconsistencyCannotBeReportedAsACompleteSuccessfulRead(String path) throws Exception {
        blockchain.addBlock(blockchain.createCandidate(mapper.readTree("{\"operacao\":\"DESCONHECIDA\"}")));
        assertThat(blockchain.validate().valid()).isTrue();
        mvc.perform(get(path)).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.codigo").value("OPERACAO_INCONSISTENTE"));
    }

    @Test
    void structuralInconsistencyAndUnexpectedFailuresDoNotLeakInternals() throws Exception {
        var source = mock(BlockchainService.class);
        var corrupt = new ArrayList<>(blockchain.chain());
        var original = corrupt.getFirst();
        corrupt.set(0, new Block(0, original.timestamp(), original.data(), original.previousHash(), "f".repeat(64)));
        when(source.chain()).thenReturn(corrupt);
        api(source, NodeProperties.Role.COORDENADOR).perform(get("/api/blockchain"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.codigo").value("INTEGRIDADE_INVALIDA"));
        when(source.chain()).thenThrow(new IllegalStateException("detalhe-secreto"));
        var response = api(source, NodeProperties.Role.COORDENADOR).perform(get("/api/blockchain"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("detalhe-secreto", "stackTrace", "IllegalStateException");
    }

    @Test
    void malformedBodiesAndUnknownResourcesUseStandardErrors() throws Exception {
        mvc.perform(post("/api/properties").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.codigo").value("DADOS_INVALIDOS"));
        mvc.perform(get("/api/nao-existe")).andExpect(status().isNotFound()).andExpect(jsonPath("$.codigo").isString());
        mvc.perform(post("/api/blockchain").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed());
    }
}
