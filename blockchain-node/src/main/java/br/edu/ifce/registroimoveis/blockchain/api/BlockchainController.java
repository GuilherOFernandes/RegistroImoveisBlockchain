package br.edu.ifce.registroimoveis.blockchain.api;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainValidator;
import br.edu.ifce.registroimoveis.blockchain.core.ValidationResult;
import br.edu.ifce.registroimoveis.blockchain.property.*;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import br.edu.ifce.registroimoveis.blockchain.replication.MajorityCoordinator;

@RestController
@RequestMapping("/api")
public class BlockchainController {
    private final BlockchainService blockchain;
    private final BlockchainValidator validator;
    private final PropertyService properties;
    private final PropertyStateReconstructor reconstructor;
    private final NodeProperties node;
    private final MajorityCoordinator majority;

    public BlockchainController(BlockchainService blockchain, BlockchainValidator validator, PropertyService properties,
                                PropertyStateReconstructor reconstructor, NodeProperties node, MajorityCoordinator majority) {
        this.blockchain = blockchain;
        this.validator = validator;
        this.properties = properties;
        this.reconstructor = reconstructor;
        this.node = node;
        this.majority = majority;
    }

    @GetMapping("/properties")
    public List<Property> properties() { majority.requireReadable(); return properties.list(); }

    @GetMapping("/properties/{id}/history")
    public List<PropertyHistoryEntry> history(@PathVariable String id) { majority.requireReadable(); return properties.history(id); }

    @GetMapping("/blockchain")
    public List<Block> chain() {
        majority.requireReadable();
        var snapshot = blockchain.chain();
        reconstructor.reconstruct(snapshot);
        return snapshot;
    }

    @GetMapping("/blockchain/validate")
    public ValidationResult validate() {
        majority.requireReadable();
        var snapshot = blockchain.chain();
        reconstructor.reconstruct(snapshot);
        return validator.validate(snapshot);
    }

    @PostMapping("/properties")
    public ResponseEntity<MajorityCoordinator.ConfirmedOperation> register(@RequestBody RegisterPropertyRequest request) {
        requireCoordinator();
        return ResponseEntity.status(201).body(majority.register(request));
    }

    @PostMapping("/properties/{id}/transfer")
    public MajorityCoordinator.ConfirmedOperation transfer(@PathVariable String id, @RequestBody TransferInput request) {
        requireCoordinator();
        return majority.transfer(new TransferPropertyRequest(id, request.novoProprietario()));
    }

    private void requireCoordinator() {
        if (node.role() != NodeProperties.Role.COORDENADOR) {
            throw new ApiException(409, "FUNCAO_INCOMPATIVEL", "Somente o coordenador pode receber operações de escrita imobiliária.");
        }
    }

    public record TransferInput(String novoProprietario) {
    }
}
