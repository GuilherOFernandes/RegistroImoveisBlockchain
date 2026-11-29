package br.edu.ifce.registroimoveis.blockchain.property;

import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class PropertyService {
    private final BlockchainService blockchain;
    private final PropertyStateReconstructor reconstructor;

    public PropertyService(BlockchainService blockchain, PropertyStateReconstructor reconstructor) {
        this.blockchain = blockchain;
        this.reconstructor = reconstructor;
    }

    public Block prepareRegistration(RegisterPropertyRequest request) {
        synchronized (blockchain) {
            if (request == null) {
                throw invalid("A solicitação de cadastro é obrigatória.");
            }
            var id = PropertyFields.identifier(request.imovelId());
            var address = PropertyFields.required(request.endereco(), "O endereço");
            var owner = PropertyFields.required(request.proprietario(), "O proprietário");
            var state = reconstructor.reconstruct(blockchain.chain());
            if (state.properties().stream().anyMatch(property -> property.imovelId().equals(id))) {
                throw new PropertyDomainException(PropertyDomainException.Code.DUPLICATE_PROPERTY,
                        "O imóvel " + id + " já está cadastrado.");
            }
            var data = JsonNodeFactory.instance.objectNode();
            data.put("operacao", OperationType.CADASTRO.name());
            data.put("imovelId", id);
            data.put("endereco", address);
            data.put("proprietario", owner);
            return blockchain.createCandidate(data);
        }
    }

    public Block prepareTransfer(TransferPropertyRequest request) {
        synchronized (blockchain) {
            if (request == null) {
                throw invalid("A solicitação de transferência é obrigatória.");
            }
            var id = PropertyFields.identifier(request.imovelId());
            var next = PropertyFields.required(request.novoProprietario(), "O novo proprietário");
            var property = find(reconstructor.reconstruct(blockchain.chain()), id);
            if (PropertyFields.sameOwner(property.proprietario(), next)) {
                throw new PropertyDomainException(PropertyDomainException.Code.SAME_OWNER,
                        "O novo proprietário deve ser diferente do proprietário atual.");
            }
            var data = JsonNodeFactory.instance.objectNode();
            data.put("operacao", OperationType.TRANSFERENCIA.name());
            data.put("imovelId", id);
            data.put("proprietarioAnterior", property.proprietario());
            data.put("novoProprietario", next);
            return blockchain.createCandidate(data);
        }
    }

    /** Inclusão interna local; não representa autorização ou confirmação distribuída. */
    public Property includeLocal(Block candidate) {
        synchronized (blockchain) {
            if (candidate == null) {
                throw invalid("O bloco candidato é obrigatório.");
            }
            var last = blockchain.lastBlock();
            if (candidate.index() != last.index() + 1 || !last.hash().equals(candidate.previousHash())) {
                throw new PropertyDomainException(PropertyDomainException.Code.OPERATION_CONFLICT,
                        "O candidato está desatualizado ou não corresponde ao último bloco da cadeia.");
            }
            var proposed = new ArrayList<>(blockchain.chain());
            proposed.add(candidate);
            // Revalida também a semântica imediatamente antes da inclusão, sem confiar no chamador.
            var state = reconstructor.reconstruct(proposed);
            var id = PropertyFields.identifier(candidate.data().path("imovelId").textValue());
            var property = find(state, id);
            blockchain.addBlock(candidate);
            return property;
        }
    }

    public Property registerLocal(RegisterPropertyRequest request) {
        // O monitor da blockchain coordena diferentes instâncias deste serviço e escritores do núcleo.
        synchronized (blockchain) {
            return includeLocal(prepareRegistration(request));
        }
    }

    public Property transferLocal(TransferPropertyRequest request) {
        synchronized (blockchain) {
            return includeLocal(prepareTransfer(request));
        }
    }

    public List<Property> list() {
        return reconstructor.reconstruct(blockchain.chain()).properties();
    }

    public List<PropertyHistoryEntry> history(String identifier) {
        var id = PropertyFields.identifier(identifier);
        var state = reconstructor.reconstruct(blockchain.chain());
        find(state, id);
        return state.history().stream().filter(entry -> entry.imovelId().equals(id)).toList();
    }

    private Property find(PropertyStateReconstructor.State state, String id) {
        return state.properties().stream().filter(property -> property.imovelId().equals(id)).findFirst()
                .orElseThrow(() -> new PropertyDomainException(PropertyDomainException.Code.PROPERTY_NOT_FOUND,
                        "O imóvel " + id + " não foi encontrado."));
    }

    private PropertyDomainException invalid(String message) {
        return new PropertyDomainException(PropertyDomainException.Code.INVALID_INPUT, message);
    }
}
