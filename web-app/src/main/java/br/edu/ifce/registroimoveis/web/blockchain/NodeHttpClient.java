package br.edu.ifce.registroimoveis.web.blockchain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class NodeHttpClient {
    private final RestClient http;
    private final ObjectMapper mapper;

    public NodeHttpClient(BlockchainProperties settings, ObjectMapper mapper) {
        this.mapper = mapper;
        var client = HttpClient.newBuilder().connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(settings.readTimeout());
        this.http = RestClient.builder().requestFactory(factory).messageConverters(converters -> {
            converters.removeIf(MappingJackson2HttpMessageConverter.class::isInstance);
            converters.add(new MappingJackson2HttpMessageConverter(mapper));
        }).build();
    }

    public JsonNode get(URI uri) {
        try {
            var body = http.get().uri(uri).accept(MediaType.APPLICATION_JSON).retrieve()
                    .onStatus(status -> status.value() != 200, (request, response) -> { throw remoteError(response); })
                    .body(JsonNode.class);
            if (body == null) { throw invalidResponse(); }
            return body;
        } catch (RestClientException exception) {
            throw communicationFailure();
        }
    }

    public void post(URI uri, Object body) {
        try {
            // Uma única tentativa, sem redirecionamentos e sem reutilizar o fluxo de consultas alternativas.
            http.post().uri(uri).contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
                    .onStatus(status -> true, (request, response) -> {
                        if (response.getStatusCode().is2xxSuccessful()) {
                            throw new RemoteNodeException(503, "CONFIRMACAO_INDISPONIVEL",
                                    "A confirmação distribuída ainda não está disponível. A escrita não pode ser apresentada como confirmada.");
                        }
                        throw remoteError(response);
                    }).toBodilessEntity();
        } catch (RestClientException exception) {
            throw new RemoteNodeException(503, "ESCRITA_INCONCLUSIVA",
                    "Não foi possível obter a confirmação do coordenador. A solicitação não foi repetida automaticamente.");
        }
    }

    private RemoteNodeException remoteError(ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String code = "";
        try {
            var body = mapper.readTree(response.getBody());
            if (body != null) { code = body.path("codigo").asText(""); }
        } catch (IOException ignored) {
            // A classificação HTTP não depende de mensagens arbitrárias do servidor remoto.
        }
        return switch (status) {
            case 400 -> new RemoteNodeException(400, "DADOS_INVALIDOS", "Os dados informados são inválidos.");
            case 404 -> "IMOVEL_NAO_ENCONTRADO".equals(code)
                    ? new RemoteNodeException(404, code, "O imóvel não foi encontrado no nó consultado.") : invalidResponse();
            case 409 -> new RemoteNodeException(409,
                    java.util.Set.of("IMOVEL_DUPLICADO", "PROPRIETARIO_INALTERADO", "CONFLITO_DE_OPERACAO", "FUNCAO_INCOMPATIVEL").contains(code)
                            ? code : "CONFLITO_DE_OPERACAO", "A operação é incompatível com o estado ou a função do nó.");
            case 500 -> new RemoteNodeException(500,
                    java.util.Set.of("INTEGRIDADE_INVALIDA", "OPERACAO_INCONSISTENTE").contains(code) ? code : "ERRO_NO_NO",
                    "O nó informou uma inconsistência ou falha interna. Não é possível fornecer uma resposta confiável.");
            case 503 -> "CONFIRMACAO_INDISPONIVEL".equals(code)
                    ? new RemoteNodeException(503, code, "A confirmação distribuída por maioria ainda não está disponível. Nenhuma operação foi confirmada.")
                    : communicationFailure();
            default -> invalidResponse();
        };
    }

    static RemoteNodeException invalidResponse() {
        return new RemoteNodeException(503, "RESPOSTA_INVALIDA", "O nó não apresentou uma resposta válida para a consulta.");
    }

    private RemoteNodeException communicationFailure() {
        return new RemoteNodeException(503, "FALHA_DE_COMUNICACAO", "Não foi possível consultar o nó dentro do prazo configurado.");
    }
}
