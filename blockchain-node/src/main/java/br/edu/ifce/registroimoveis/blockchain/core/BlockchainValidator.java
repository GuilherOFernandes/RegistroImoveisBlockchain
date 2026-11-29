package br.edu.ifce.registroimoveis.blockchain.core;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class BlockchainValidator {
    private final HashGenerator hashes;
    private final GenesisBlockFactory genesis;

    public BlockchainValidator(HashGenerator hashes, GenesisBlockFactory genesis) {
        this.hashes = hashes;
        this.genesis = genesis;
    }

    public ValidationResult validate(List<Block> chain) {
        if (chain == null || chain.isEmpty()) {
            return ValidationResult.failure(null, "A blockchain não pode ser nula ou vazia.");
        }
        for (int position = 0; position < chain.size(); position++) {
            var block = chain.get(position);
            if (block == null || block.timestamp() == null || block.data() == null
                    || block.data().isNull() || !isHash(block.hash()) || !isHash(block.previousHash())) {
                return ValidationResult.failure(position, "O bloco possui atributos obrigatórios ausentes ou inválidos.");
            }
            if (block.index() != position) {
                return ValidationResult.failure(position, "O índice do bloco não corresponde à sequência da cadeia.");
            }
            var calculated = hashes.generate(block.index(), block.timestamp(), block.data(), block.previousHash());
            if (!calculated.equals(block.hash())) {
                return ValidationResult.failure(position, "O hash armazenado não corresponde ao conteúdo do bloco.");
            }
            if (position == 0 && !genesis.create().equals(block)) {
                return ValidationResult.failure(position, "O primeiro bloco não corresponde ao bloco gênese esperado.");
            }
            if (position > 0 && !chain.get(position - 1).hash().equals(block.previousHash())) {
                return ValidationResult.failure(position, "O hash anterior não corresponde ao bloco precedente.");
            }
        }
        return ValidationResult.success();
    }

    private boolean isHash(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }
}
