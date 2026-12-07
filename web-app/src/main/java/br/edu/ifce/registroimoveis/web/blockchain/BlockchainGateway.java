package br.edu.ifce.registroimoveis.web.blockchain;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

@Service
public class BlockchainGateway {
    private final BlockchainProperties settings;
    private final NodeHttpClient http;

    public BlockchainGateway(BlockchainProperties settings, NodeHttpClient http) {
        this.settings = settings;
        this.http = http;
    }

    public QueryResult properties() {
        return read(body -> {
            require(body.isArray());
            for (var item : body) {
                texts(item, "imovelId", "endereco", "proprietario", "dataCadastro");
                instant(item.path("dataCadastro"));
            }
        }, "api", "properties");
    }

    public QueryResult history(String id) {
        return read(body -> {
            require(body.isArray() && !body.isEmpty());
            for (var item : body) {
                texts(item, "imovelId", "operacao", "proprietarioResultante", "dataHora", "hashBloco");
                instant(item.path("dataHora"));
                require(item.path("indiceBloco").isIntegralNumber() && item.path("indiceBloco").longValue() > 0);
                require(item.path("hashBloco").asText().matches("[0-9a-f]{64}"));
                String type = item.path("operacao").asText();
                require(type.equals("CADASTRO") || type.equals("TRANSFERENCIA"));
                if (type.equals("TRANSFERENCIA")) { texts(item, "proprietarioAnterior"); }
            }
        }, "api", "properties", id, "history");
    }

    public QueryResult chain() {
        return read(body -> {
            require(body.isArray() && !body.isEmpty());
            for (int index = 0; index < body.size(); index++) {
                var block = body.get(index);
                texts(block, "timestamp", "previousHash", "hash");
                instant(block.path("timestamp"));
                require(block.path("index").isIntegralNumber() && block.path("index").longValue() == index);
                require(block.hasNonNull("data"));
                require(block.path("hash").asText().matches("[0-9a-f]{64}")
                        && block.path("previousHash").asText().matches("[0-9a-f]{64}"));
            }
        }, "api", "blockchain");
    }

    public QueryResult validate() {
        return read(body -> {
            require(body.isObject() && body.path("valid").isBoolean());
            texts(body, "message");
            if (!body.path("valid").booleanValue()) {
                throw new RemoteNodeException(500, "INTEGRIDADE_INVALIDA", "O nó informou que a blockchain é inválida.", null, body);
            }
        }, "api", "blockchain", "validate");
    }

    public NodeHttpClient.WriteResult register(RegistrationInput request) {
        return http.post(uri(settings.coordinatorUrl(), "api", "properties"), request);
    }

    public NodeHttpClient.WriteResult transfer(String id, TransferInput request) {
        return http.post(uri(settings.coordinatorUrl(), "api", "properties", id, "transfer"), request);
    }

    public List<NodeStatus> nodes() {
        var results = new ArrayList<NodeStatus>();
        for (var target : settings.targets()) {
            String state = "NAO_INFORMADO";
            try {
                var status = http.get(uri(target.url(), "internal", "status"));
                if (target.nodeId().equals(status.path("nodeId").asText()) && target.role().equals(status.path("role").asText())) {
                    var reported = status.path("state").asText();
                    if (java.util.Set.of("VALIDA", "RECUPERANDO", "DESATUALIZADO", "DIVERGENTE", "COORDENADOR_INDISPONIVEL",
                            "INTEGRIDADE_COMPROMETIDA", "RECUPERACAO_BLOQUEADA").contains(reported)) { state = reported; }
                }
            } catch (RemoteNodeException unavailable) { /* Estado opcional; não converte indisponibilidade em sucesso. */ }
            try {
                var health = http.get(uri(target.url(), "actuator", "health"));
                require("UP".equals(health.path("status").asText()));
                var info = http.get(uri(target.url(), "api", "node-info"));
                texts(info, "nodeId", "role");
                require(target.role().equals(info.path("role").asText()));
                require(target.nodeId().equals(info.path("nodeId").asText()));
                results.add(new NodeStatus(info.path("nodeId").asText(), target.role(), true, state));
            } catch (RemoteNodeException exception) {
                results.add(new NodeStatus(target.nodeId(), target.role(), false, state));
            }
        }
        return List.copyOf(results);
    }

    private QueryResult read(Consumer<JsonNode> check, String... segments) {
        boolean replicaMiss = false;
        var targets = settings.targets();
        for (int index = 0; index < targets.size(); index++) {
            try {
                var body = http.get(uri(targets.get(index).url(), segments));
                check.accept(body);
                return new QueryResult(body, targets.get(index).nodeId());
            } catch (RemoteNodeException exception) {
                if (exception.status() == 404 && index > 0) { replicaMiss = true; continue; }
                if (exception.status() != 503) { throw exception; }
            }
        }
        if (replicaMiss) {
            throw new RemoteNodeException(503, "CONSULTA_INCONCLUSIVA",
                    "O coordenador está indisponível e as réplicas consultadas podem estar desatualizadas. Não foi possível determinar a existência do imóvel.");
        }
        throw new RemoteNodeException(503, "NOS_INDISPONIVEIS", "Nenhum nó apresentou uma resposta disponível e válida para a consulta.");
    }

    private URI uri(URI base, String... segments) {
        return UriComponentsBuilder.fromUri(base).pathSegment(segments).build().encode().toUri();
    }

    private void texts(JsonNode body, String... fields) {
        for (var field : fields) { require(body.path(field).isTextual() && !body.path(field).asText().isBlank()); }
    }

    private void instant(JsonNode value) {
        try { Instant.parse(value.asText()); }
        catch (java.time.format.DateTimeParseException exception) { throw NodeHttpClient.invalidResponse(); }
    }

    private void require(boolean condition) {
        if (!condition) { throw NodeHttpClient.invalidResponse(); }
    }

    public record RegistrationInput(String imovelId, String endereco, String proprietario) {
    }
    public record TransferInput(String novoProprietario) {
    }
    public record NodeStatus(String nodeId, String role, boolean disponivel, String estado) {
    }
    public record QueryResult(JsonNode body, String nodeId) {
    }
}
