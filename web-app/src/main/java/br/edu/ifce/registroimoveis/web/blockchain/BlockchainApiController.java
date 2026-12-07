package br.edu.ifce.registroimoveis.web.blockchain;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class BlockchainApiController {
    private final BlockchainGateway gateway;

    public BlockchainApiController(BlockchainGateway gateway) { this.gateway = gateway; }

    @GetMapping("/properties")
    public ResponseEntity<JsonNode> properties() { return response(gateway.properties()); }
    @GetMapping("/properties/{id}/history")
    public ResponseEntity<JsonNode> history(@PathVariable String id) { return response(gateway.history(id)); }
    @GetMapping("/blockchain")
    public ResponseEntity<JsonNode> chain() { return response(gateway.chain()); }
    @GetMapping("/blockchain/validate")
    public ResponseEntity<JsonNode> validate() { return response(gateway.validate()); }
    @GetMapping("/nodes")
    public List<BlockchainGateway.NodeStatus> nodes() { return gateway.nodes(); }
    @PostMapping("/properties")
    public ResponseEntity<JsonNode> register(@RequestBody BlockchainGateway.RegistrationInput request) { return writeResponse(gateway.register(request)); }
    @PostMapping("/properties/{id}/transfer")
    public ResponseEntity<JsonNode> transfer(@PathVariable String id, @RequestBody BlockchainGateway.TransferInput request) { return writeResponse(gateway.transfer(id, request)); }

    private ResponseEntity<JsonNode> writeResponse(NodeHttpClient.WriteResult result) {
        return ResponseEntity.status(result.status()).body(result.body());
    }

    private ResponseEntity<JsonNode> response(BlockchainGateway.QueryResult result) {
        return ResponseEntity.ok().header("X-Blockchain-Node", result.nodeId()).body(result.body());
    }
}
