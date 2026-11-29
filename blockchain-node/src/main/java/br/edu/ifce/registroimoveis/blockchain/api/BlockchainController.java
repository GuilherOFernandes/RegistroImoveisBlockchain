package br.edu.ifce.registroimoveis.blockchain.api;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainValidator;
import br.edu.ifce.registroimoveis.blockchain.core.ValidationResult;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class BlockchainController {
    private final BlockchainService blockchain;
    private final BlockchainValidator validator;
    private final PropertyService properties;
    private final PropertyStateReconstructor reconstructor;
    private final NodeProperties node;

    public BlockchainController(BlockchainService blockchain, BlockchainValidator validator, PropertyService properties,
                                PropertyStateReconstructor reconstructor, NodeProperties node) {
        this.blockchain = blockchain;
        this.validator = validator;
        this.properties = properties;
        this.reconstructor = reconstructor;
        this.node = node;
    }

    @GetMapping("/properties")
    public List<Property> properties() { return properties.list(); }

    @GetMapping("/properties/{id}/history")
    public List<PropertyHistoryEntry> history(@PathVariable String id) { return properties.history(id); }

    @GetMapping("/blockchain")
    public List<Block> chain() {
        var snapshot = blockchain.chain();
        reconstructor.reconstruct(snapshot);
        return snapshot;
    }

    @GetMapping("/blockchain/validate")
    public ValidationResult validate() {
        var snapshot = blockchain.chain();
        reconstructor.reconstruct(snapshot);
        return validator.validate(snapshot);
    }

    @PostMapping("/properties")
    public void register(@RequestBody RegisterPropertyRequest request) {
        requireCoordinator();
        properties.prepareRegistration(request);
        confirmationUnavailable();
    }

    @PostMapping("/properties/{id}/transfer")
    public void transfer(@PathVariable String id, @RequestBody TransferInput request) {
        requireCoordinator();
        properties.prepareTransfer(new TransferPropertyRequest(id, request.novoProprietario()));
        confirmationUnavailable();
    }

    private void requireCoordinator() {
        if (node.role() != NodeProperties.Role.COORDENADOR) {
            throw new ApiException(409, "FUNCAO_INCOMPATIVEL", "Somente o coordenador pode receber operações de escrita imobiliária.");
        }
    }

    private void confirmationUnavailable() {
        throw new ApiException(503, "CONFIRMACAO_INDISPONIVEL",
                "A confirmação distribuída por maioria ainda não está disponível. Nenhuma operação foi confirmada.");
    }

    public record TransferInput(String novoProprietario) {
    }
}
