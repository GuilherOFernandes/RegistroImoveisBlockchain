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

@Component
public class NodePeerClient {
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

    private <T> T get(URI node, String path, Class<T> type) {
        try {
            var response = http.get().uri(node.resolve(path)).retrieve()
                    .onStatus(status -> status.value() != 200, (request, result) -> {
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
            throw new ApiException(503, "FALHA_DE_COMUNICACAO", "Não foi possível consultar o nó dentro do prazo configurado.");
        }
    }

    private ApiException invalidResponse() {
        return new ApiException(503, "RESPOSTA_INVALIDA", "O nó não apresentou uma resposta HTTP válida para a consulta.");
    }

    private record Health(String status) {
    }
}
