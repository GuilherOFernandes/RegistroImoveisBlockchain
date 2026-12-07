package br.edu.ifce.registroimoveis.blockchain.communication;

import br.edu.ifce.registroimoveis.blockchain.NodeInfoController.NodeInfo;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyStateReconstructor;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import br.edu.ifce.registroimoveis.blockchain.replication.ProposalStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class NodePeerClient {
    private static final Logger LOG = LoggerFactory.getLogger(NodePeerClient.class);
    private final RestClient http;
    private final PropertyStateReconstructor reconstructor;
    private final ObjectMapper mapper;

    public NodePeerClient(NodeHttpProperties settings, ObjectMapper mapper, PropertyStateReconstructor reconstructor) {
        var client = HttpClient.newBuilder().connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(settings.readTimeout());
        this.http = RestClient.builder().requestFactory(factory).messageConverters(converters -> {
            converters.removeIf(MappingJackson2HttpMessageConverter.class::isInstance);
            converters.add(new MappingJackson2HttpMessageConverter(mapper));
        }).build();
        this.reconstructor = reconstructor;
        this.mapper = mapper;
    }

    public boolean available(URI node) {
        try {
            return "UP".equals(get(node, "/actuator/health", Health.class).status());
        } catch (ApiException exception) {
            return false;
        }
    }

    public NodeInfo info(URI node) {
        var info = get(node, "/api/node-info", NodeInfo.class);
        if (info.nodeId() == null || info.nodeId().isBlank() || info.role() == null) {
            throw invalidResponse();
        }
        return info;
    }

    public List<Block> chain(URI node) {
        var blocks = get(node, "/api/blockchain", Block[].class);
        var chain = Arrays.asList(blocks);
        reconstructor.reconstruct(chain);
        return List.copyOf(chain);
    }

    public ProposalStatus prepare(URI node, BlockProposal proposal) { return send(node, "/internal/proposals", proposal); }
    public ProposalStatus confirm(URI node, BlockProposal proposal) { return send(node, "/internal/proposals/" + proposal.proposalId() + "/confirm", proposal); }
    public ProposalStatus cancel(URI node, BlockProposal proposal) { return send(node, "/internal/proposals/" + proposal.proposalId() + "/cancel", proposal); }
    public ProposalStatus proposalStatus(URI node, String id) { return get(node, "/internal/proposals/" + id, ProposalStatus.class); }
    public br.edu.ifce.registroimoveis.blockchain.replication.RecoverySnapshot recovery(URI node) {
        return get(node, "/internal/recovery", br.edu.ifce.registroimoveis.blockchain.replication.RecoverySnapshot.class);
    }

    private ProposalStatus send(URI node, String path, BlockProposal proposal) {
        try {
            var receipt = http.post().uri(node.resolve(path)).body(proposal).retrieve()
                    .onStatus(status -> status.value() != 200, (request, response) -> {
                        throw new ApiException(response.getStatusCode().value(), "FALHA_DE_REPLICACAO", "A réplica rejeitou ou não confirmou a mensagem de replicação.");
                    }).body(ProposalStatus.class);
            if (receipt == null) { throw invalidResponse(); }
            return receipt;
        } catch (RestClientException failure) {
            diagnose(node, path.endsWith("/confirm") ? "confirmacao" : path.endsWith("/cancel") ? "cancelamento" : "preparo",
                    proposal.proposalId(), failure);
            Throwable cause = failure;
            while (cause != null) {
                if (cause instanceof java.net.ConnectException || cause instanceof java.net.UnknownHostException) {
                    throw new ApiException(503, "FALHA_DE_CONEXAO", "Não foi possível estabelecer conexão com a réplica.", proposal.proposalId(), failure);
                }
                cause = cause.getCause();
            }
            throw new ApiException(503, "RESULTADO_REMOTO_INCERTO", "A mensagem pode ter sido processada remotamente; é necessário consultar o estado da proposta.", proposal.proposalId(), failure);
        }
    }

    private <T> T get(URI node, String path, Class<T> type) {
        try {
            var response = http.get().uri(node.resolve(path)).retrieve()
                    .onStatus(status -> status.value() != 200, (request, result) -> {
                        if (result.getStatusCode().value() == 404 && type == ProposalStatus.class) {
                            throw new ApiException(404, "PROPOSTA_NAO_ENCONTRADA", "A proposta não foi encontrada no coordenador consultado.");
                        }
                        if (result.getStatusCode().value() == 500) {
                            String code = "ERRO_NO_NO";
                            try {
                                var error = mapper.readTree(result.getBody());
                                var reported = error == null ? "" : error.path("codigo").asText();
                                if (java.util.Set.of("INTEGRIDADE_INVALIDA", "OPERACAO_INCONSISTENTE").contains(reported)) { code = reported; }
                            } catch (java.io.IOException ignored) { }
                            throw new ApiException(500, code, "O nó informou uma inconsistência ou falha interna.");
                        }
                        throw invalidResponse();
                    })
                    .body(type);
            if (response == null) { throw invalidResponse(); }
            return response;
        } catch (RestClientException exception) {
            String proposalId = type == ProposalStatus.class ? path.substring(path.lastIndexOf('/') + 1) : null;
            diagnose(node, type == ProposalStatus.class ? "consulta-proposta" : "consulta", proposalId, exception);
            throw new ApiException(503, "FALHA_DE_COMUNICACAO", "Não foi possível consultar o nó dentro do prazo configurado.", proposalId, exception);
        }
    }

    private void diagnose(URI node, String stage, String proposalId, RestClientException failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) { root = root.getCause(); }
        // Não registra corpo, nomes, endereços ou mensagens arbitrárias do servidor remoto.
        LOG.warn("Falha HTTP: destino={}, etapa={}, proposta={}, tipo={}, causa={}",
                node, stage, proposalId, failure.getClass().getName(), root.getClass().getName());
    }

    private ApiException invalidResponse() {
        return new ApiException(503, "RESPOSTA_INVALIDA", "O nó não apresentou uma resposta HTTP válida para a consulta.");
    }

    private record Health(String status) {
    }
}
