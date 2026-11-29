package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.databind.node.NullNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

class BlockchainValidatorTests extends CoreTestSupport {
    @Test
    void legitimateExternalChainIsValidAndRemainsUnchanged() {
        var chain = validChain();
        var before = List.copyOf(chain);
        assertThat(validator.validate(chain)).isEqualTo(ValidationResult.success());
        assertThat(chain).isEqualTo(before);
    }

    @Test
    void changedDataIsDetected() {
        var chain = validChain();
        var block = chain.get(1);
        chain.set(1, new Block(1, block.timestamp(), json("{\"operation\":\"ALTERADA\"}"), block.previousHash(), block.hash()));
        assertInvalidAt(chain, 1);
    }

    @Test
    void changedTimestampIsDetected() {
        var chain = validChain();
        var block = chain.get(1);
        chain.set(1, new Block(1, block.timestamp().plusSeconds(1), block.data(), block.previousHash(), block.hash()));
        assertInvalidAt(chain, 1);
    }

    @Test
    void changedHashIsDetected() {
        var chain = validChain();
        var block = chain.get(1);
        chain.set(1, new Block(1, block.timestamp(), block.data(), block.previousHash(), "f".repeat(64)));
        assertInvalidAt(chain, 1);
    }

    @Test
    void changedPreviousHashIsDetectedEvenIfBlockHashIsRecalculated() {
        var chain = validChain();
        var block = chain.get(1);
        chain.set(1, signed(1, block.timestamp(), block.data(), "f".repeat(64)));
        var result = assertInvalidAt(chain, 1);
        assertThat(result.message()).contains("bloco precedente");
    }

    @Test
    void changedPreviousHashWithoutRecalculatingIsDetected() {
        var chain = validChain();
        var block = chain.get(1);
        chain.set(1, new Block(1, block.timestamp(), block.data(), "f".repeat(64), block.hash()));
        assertInvalidAt(chain, 1);
    }

    @Test
    void incorrectIndexIsDetectedEvenIfHashIsRecalculated() {
        var chain = validChain();
        var block = chain.get(1);
        chain.set(1, signed(9, block.timestamp(), block.data(), block.previousHash()));
        assertThat(assertInvalidAt(chain, 1).message()).contains("índice");
    }

    @Test
    void removalOfIntermediateBlockIsDetected() {
        var chain = validChain();
        chain.remove(1);
        assertInvalidAt(chain, 1);
    }

    @Test
    void substitutedGenesisIsRejectedEvenWithRecalculatedHash() {
        var block = genesis.create();
        var substituted = signed(0, block.timestamp(), json("{\"type\":\"OUTRO-GENESE\"}"), block.previousHash());
        assertThat(assertInvalidAt(List.of(substituted), 0).message()).contains("gênese esperado");
    }

    @Test
    void nullAndEmptyChainsAreInvalid() {
        assertThat(validator.validate(null).valid()).isFalse();
        assertThat(validator.validate(List.of()).valid()).isFalse();
        assertThat(validator.validate(List.of()).blockIndex()).isNull();
    }

    @ParameterizedTest
    @MethodSource("invalidBlocks")
    void missingOrInvalidRequiredFieldsAreRejected(Block invalid) {
        assertInvalidAt(Arrays.asList(genesis.create(), invalid), 1);
    }

    static Stream<Block> invalidBlocks() {
        var time = GenesisBlockFactory.TIMESTAMP;
        var data = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        var zero = "0".repeat(64);
        return Stream.of(null,
                new Block(1, null, data, zero, zero),
                new Block(1, time, null, zero, zero),
                new Block(1, time, NullNode.instance, zero, zero),
                new Block(1, time, data, null, zero),
                new Block(1, time, data, "inválido", zero),
                new Block(1, time, data, "g".repeat(64), zero),
                new Block(1, time, data, zero, null),
                new Block(1, time, data, zero, "curto"),
                new Block(-1, time, data, zero, zero));
    }

    @Test
    void nullGenesisIsInvalid() {
        assertInvalidAt(Arrays.asList((Block) null), 0);
    }

    @Test
    void fullyRecalculatedChainCanPassStructuralValidation() {
        var original = validChain();
        var changed = new ArrayList<Block>();
        changed.add(genesis.create());
        for (int index = 1; index < original.size(); index++) {
            changed.add(signed(index, original.get(index).timestamp(), json("{\"operation\":\"RECALCULADA\"}"), changed.getLast().hash()));
        }
        assertThat(changed).isNotEqualTo(original);
        assertThat(validator.validate(changed).valid()).isTrue();
    }

    private ValidationResult assertInvalidAt(List<Block> chain, int position) {
        var before = new ArrayList<>(chain);
        var result = validator.validate(chain);
        assertThat(result.valid()).isFalse();
        assertThat(result.blockIndex()).isEqualTo(position);
        assertThat(result.message()).isNotBlank();
        assertThat(chain).isEqualTo(before);
        return result;
    }
}
