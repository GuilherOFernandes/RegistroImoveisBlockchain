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
    private final RestClient writes;
    private final ObjectMapper mapper;

    public NodeHttpClient(BlockchainProperties settings, ObjectMapper mapper) {
        this.mapper = mapper;
        var client = HttpClient.newBuilder().connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.http = create(client, settings.readTimeout(), mapper);
        this.writes = create(client, settings.writeTimeout(), mapper);
    }

    private RestClient create(HttpClient client, java.time.Duration timeout, ObjectMapper mapper) {
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        return RestClient.builder().requestFactory(factory).messageConverters(converters -> {
            converters.removeIf(MappingJackson2HttpMessageConverter.class::isInstance);
            converters.add(new MappingJackson2HttpMessageConverter(mapper));
        }).build();
    }

    public JsonNode get(URI uri) {
        try {
            var body = http.get().uri(uri).accept(MediaType.APPLICATION_JSON).retrieve()
                    .onStatus(status -> status.value() != 200, (request, response) -> { throw remoteError(response, uri.getPath().endsWith("/api/blockchain/validate")); })
                    .body(JsonNode.class);
            if (body == null) { throw invalidResponse(); }
            return body;
        } catch (RestClientException exception) {
            throw communicationFailure();
        }
    }

    public WriteResult post(URI uri, Object body) {
        try {
            // Uma única tentativa, sem redirecionamentos e sem reutilizar o fluxo de consultas alternativas.
            int expected = uri.getPath().endsWith("/transfer") ? 200 : 201;
            var response = writes.post().uri(uri).contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, result) -> {
                        throw remoteError(result);
                    }).toEntity(JsonNode.class);
            var result = response.getBody();
            if (response.getStatusCode().value() != expected || result == null
                    || !result.path("bloco").path("index").isIntegralNumber()
                    || result.path("bloco").path("index").longValue() < 1
                    || !result.path("bloco").path("hash").asText().matches("[0-9a-f]{64}")
                    || !result.path("propostaId").asText().equals(result.path("bloco").path("hash").asText())) {
                throw new RemoteNodeException(503, "RESULTADO_INCERTO", "O coordenador não apresentou uma confirmação válida. Não repita automaticamente a operação.");
            }
            return new WriteResult(expected, result);
        } catch (RestClientException exception) {
            throw new RemoteNodeException(503, "ESCRITA_INCONCLUSIVA",
                    "Não foi possível obter a confirmação do coordenador. A solicitação não foi repetida automaticamente.");
        }
    }

    private RemoteNodeException remoteError(ClientHttpResponse response) throws IOException {
        return remoteError(response, false);
    }
    private RemoteNodeException remoteError(ClientHttpResponse response, boolean validationRequest) throws IOException {
        int status = response.getStatusCode().value();
        String code = "";
        String proposalId = null;
        JsonNode validation = null;
        try {
            var body = mapper.readTree(response.getBody());
            if (body != null) {
                code = body.path("codigo").asText("");
                var reported = body.path("propostaId").asText("");
                if (reported.matches("[0-9a-f]{64}")) { proposalId = reported; }
                var detail = body.path("validacao");
                if (validationRequest && java.util.Set.of("INTEGRIDADE_INVALIDA", "OPERACAO_INCONSISTENTE").contains(code)
                        && detail.path("valid").isBoolean() && !detail.path("valid").booleanValue()
                        && detail.path("message").isTextual() && detail.path("message").asText().length() <= 500
                        && (detail.path("blockIndex").isNull() || detail.path("blockIndex").isIntegralNumber() && detail.path("blockIndex").longValue() >= 0)) {
                    validation = mapper.createObjectNode().put("valid", false).put("message", detail.path("message").asText())
                            .set("blockIndex", detail.path("blockIndex"));
                }
            }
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
                    "O nó informou uma inconsistência ou falha interna. Não é possível fornecer uma resposta confiável.", proposalId, validation);
            case 503 -> switch (code) {
                case "SEM_MAIORIA" -> new RemoteNodeException(503, code, "Não houve confirmação por maioria. A proposta foi cancelada.");
                case "RESULTADO_INCERTO" -> new RemoteNodeException(503, code, "Existe uma decisão cujo resultado exige verificação. Não repita automaticamente a operação.", proposalId);
                case "OPERACAO_PENDENTE", "CANCELAMENTO_PENDENTE" -> new RemoteNodeException(503, code, "Existe uma proposta que exige resolução antes de novas escritas.", proposalId);
                case "CONFIRMACAO_INDISPONIVEL" -> new RemoteNodeException(503, code, "A confirmação distribuída não está disponível.");
                default -> communicationFailure();
            };
            default -> invalidResponse();
        };
    }

    static RemoteNodeException invalidResponse() {
        return new RemoteNodeException(503, "RESPOSTA_INVALIDA", "O nó não apresentou uma resposta válida para a consulta.");
    }

    private RemoteNodeException communicationFailure() {
        return new RemoteNodeException(503, "FALHA_DE_COMUNICACAO", "Não foi possível consultar o nó dentro do prazo configurado.");
    }

    public record WriteResult(int status, JsonNode body) {
    }
}
