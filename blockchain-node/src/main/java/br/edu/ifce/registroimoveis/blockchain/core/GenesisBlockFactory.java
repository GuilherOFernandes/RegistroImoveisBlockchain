package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import org.springframework.stereotype.Component;

@Component
public class GenesisBlockFactory {
    public static final String PREVIOUS_HASH = "0".repeat(64);
    public static final Instant TIMESTAMP = Instant.parse("2026-01-01T00:00:00Z");

    private final HashGenerator hashes;

    public GenesisBlockFactory(HashGenerator hashes) {
        this.hashes = hashes;
    }

    public Block create() {
        var data = JsonNodeFactory.instance.objectNode();
        data.put("description", "Registro de Imóveis com Blockchain");
        data.put("type", "GENESIS");
        return new Block(0, TIMESTAMP, data, PREVIOUS_HASH,
                hashes.generate(0, TIMESTAMP, data, PREVIOUS_HASH));
    }
}
