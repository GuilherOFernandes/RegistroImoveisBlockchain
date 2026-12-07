package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import br.edu.ifce.registroimoveis.blockchain.storage.NodeStorage;

@Service
public class BlockchainService {
    private final List<Block> chain = new ArrayList<>();
    private final HashGenerator hashes;
    private final BlockchainValidator validator;
    private NodeStorage storage;

    public BlockchainService(HashGenerator hashes, GenesisBlockFactory genesis, BlockchainValidator validator) {
        this.hashes = hashes;
        this.validator = validator;
        chain.add(genesis.create());
    }

    @Autowired
    public BlockchainService(HashGenerator hashes, GenesisBlockFactory genesis, BlockchainValidator validator, NodeStorage storage) {
        this(hashes, genesis, validator);
        this.storage = storage;
        chain.clear();
        if (storage.snapshot() != null) { chain.addAll(storage.snapshot().chain()); }
    }

    public NodeStorage storage() { return storage; }
    private void requireValid() { if (storage != null) { storage.requireValid(); } }

    /** Publicação local após commit durável do snapshot completo, sempre sob o monitor da cadeia. */
    public synchronized void installCommitted(List<Block> next) {
        var result = validator.validate(next);
        if (!result.valid()) { throw new IllegalArgumentException(result.message()); }
        chain.clear(); chain.addAll(next);
    }

    public synchronized Block lastBlock() {
        requireValid();
        return chain.getLast();
    }

    public synchronized int size() {
        requireValid();
        return chain.size();
    }

    public synchronized List<Block> chain() {
        requireValid();
        return List.copyOf(chain);
    }

    public synchronized Block createCandidate(JsonNode data) {
        requireValid();
        // Copia antes de calcular o hash, para usar o mesmo conteúdo no hash e no bloco.
        if (data == null || data.isNull()) {
            throw new IllegalArgumentException("Os dados do bloco são obrigatórios.");
        }
        var snapshot = JsonData.snapshot(data);
        var timestamp = Instant.now();
        var previous = chain.getLast();
        long index = previous.index() + 1;
        return new Block(index, timestamp, snapshot, previous.hash(),
                hashes.generate(index, timestamp, snapshot, previous.hash()));
    }

    public synchronized void addBlock(Block candidate) {
        requireValid();
        if (storage != null) { throw new IllegalStateException("Inclusão durável exige o protocolo de maioria."); }
        // A validação e a inclusão compartilham o mesmo monitor; candidatos obsoletos são rejeitados.
        var proposed = new ArrayList<>(chain);
        proposed.add(candidate);
        var result = validator.validate(proposed);
        if (!result.valid()) {
            throw new IllegalArgumentException("Bloco rejeitado: " + result.message());
        }
        chain.add(candidate);
    }

    public synchronized ValidationResult validate() {
        requireValid();
        return validator.validate(chain);
    }
}
