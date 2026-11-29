package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

class CoreTestSupport {
    final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    final HashGenerator hashes = new HashGenerator();
    final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
    final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);

    JsonNode json(String source) {
        try {
            return mapper.readTree(source);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    BlockchainService newChain() {
        return new BlockchainService(hashes, genesis, validator);
    }

    Block signed(long index, Instant timestamp, JsonNode data, String previousHash) {
        return new Block(index, timestamp, data, previousHash,
                hashes.generate(index, timestamp, data, previousHash));
    }

    List<Block> validChain() {
        var service = newChain();
        service.addBlock(service.createCandidate(json("{\"operation\":\"EXEMPLO-1\"}")));
        service.addBlock(service.createCandidate(json("{\"operation\":\"EXEMPLO-2\"}")));
        return new ArrayList<>(service.chain());
    }
}
