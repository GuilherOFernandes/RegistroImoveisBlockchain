package br.edu.ifce.registroimoveis.blockchain.property;

import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainValidator;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class PropertyStateReconstructor {
    private final BlockchainValidator validator;

    public PropertyStateReconstructor(BlockchainValidator validator) {
        this.validator = validator;
    }

    public State reconstruct(List<Block> chain) {
        var integrity = validator.validate(chain);
        if (!integrity.valid()) {
            throw new PropertyDomainException(PropertyDomainException.Code.STRUCTURAL_INTEGRITY,
                    "A blockchain possui integridade estrutural inválida: " + integrity.message(), integrity.blockIndex());
        }
        var properties = new LinkedHashMap<String, Property>();
        var history = new ArrayList<PropertyHistoryEntry>();
        // O gênese não representa uma operação imobiliária. Todo bloco posterior deve ser reconhecido.
        for (int position = 1; position < chain.size(); position++) {
            var block = chain.get(position);
            try {
                apply(block, properties, history);
            } catch (PropertyDomainException invalid) {
                throw new PropertyDomainException(PropertyDomainException.Code.SEMANTIC_INCONSISTENCY,
                        "Operação imobiliária inconsistente no bloco " + block.index() + ": " + invalid.getMessage(), position);
            }
        }
        return new State(new ArrayList<>(properties.values()), history);
    }

    private void apply(Block block, LinkedHashMap<String, Property> properties, List<PropertyHistoryEntry> history) {
        var data = block.data();
        var operation = text(data, "operacao");
        switch (operation) {
            case "CADASTRO" -> {
                requireFields(data, Set.of("operacao", "imovelId", "endereco", "proprietario"));
                var id = PropertyFields.identifier(text(data, "imovelId"));
                var address = PropertyFields.required(text(data, "endereco"), "O endereço");
                var owner = PropertyFields.required(text(data, "proprietario"), "O proprietário");
                if (properties.containsKey(id)) {
                    throw inconsistent("O identificador " + id + " já foi cadastrado.");
                }
                properties.put(id, new Property(id, address, owner, block.timestamp()));
                history.add(entry(block, id, OperationType.CADASTRO, null, owner));
            }
            case "TRANSFERENCIA" -> {
                requireFields(data, Set.of("operacao", "imovelId", "proprietarioAnterior", "novoProprietario"));
                var id = PropertyFields.identifier(text(data, "imovelId"));
                var previous = PropertyFields.required(text(data, "proprietarioAnterior"), "O proprietário anterior");
                var next = PropertyFields.required(text(data, "novoProprietario"), "O novo proprietário");
                var property = properties.get(id);
                if (property == null) {
                    throw inconsistent("O imóvel " + id + " não foi cadastrado.");
                }
                if (!PropertyFields.sameOwner(property.proprietario(), previous)) {
                    throw inconsistent("O proprietário anterior não corresponde ao proprietário atual do imóvel " + id + ".");
                }
                if (PropertyFields.sameOwner(property.proprietario(), next)) {
                    throw inconsistent("O novo proprietário deve ser diferente do proprietário atual.");
                }
                properties.put(id, new Property(id, property.endereco(), next, property.dataCadastro()));
                history.add(entry(block, id, OperationType.TRANSFERENCIA, property.proprietario(), next));
            }
            default -> throw inconsistent("Tipo de operação desconhecido: " + operation + ".");
        }
    }

    private PropertyHistoryEntry entry(Block block, String id, OperationType operation, String previous, String next) {
        return new PropertyHistoryEntry(id, operation, previous, next, block.timestamp(), block.index(), block.hash());
    }

    private String text(JsonNode data, String field) {
        if (!data.isObject() || !data.hasNonNull(field) || !data.get(field).isTextual()) {
            throw inconsistent("O campo " + field + " deve ser informado como texto.");
        }
        return data.get(field).textValue();
    }

    private void requireFields(JsonNode data, Set<String> fields) {
        if (data.size() != fields.size() || fields.stream().anyMatch(field -> !data.has(field))) {
            throw inconsistent("Os campos da operação não correspondem ao formato esperado.");
        }
    }

    private PropertyDomainException inconsistent(String message) {
        return new PropertyDomainException(PropertyDomainException.Code.SEMANTIC_INCONSISTENCY, message);
    }

    public record State(List<Property> properties, List<PropertyHistoryEntry> history) {
        public State {
            properties = List.copyOf(properties);
            history = List.copyOf(history);
        }
    }
}
