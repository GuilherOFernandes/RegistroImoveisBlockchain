package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class BlockchainService {
    private final List<Block> chain = new ArrayList<>();
    private final HashGenerator hashes;
    private final BlockchainValidator validator;

    public BlockchainService(HashGenerator hashes, GenesisBlockFactory genesis, BlockchainValidator validator) {
        this.hashes = hashes;
        this.validator = validator;
        chain.add(genesis.create());
    }

    public synchronized Block lastBlock() {
        return chain.getLast();
    }

    public synchronized int size() {
        return chain.size();
    }

    public synchronized List<Block> chain() {
        return List.copyOf(chain);
    }

    public synchronized Block createCandidate(JsonNode data) {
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
        return validator.validate(chain);
    }
}
