package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.databind.node.DoubleNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class HashGeneratorTests extends CoreTestSupport {
    private String hash(String data) {
        return hashes.generate(1, GenesisBlockFactory.TIMESTAMP, json(data), GenesisBlockFactory.PREVIOUS_HASH);
    }

    @Test
    void produces64LowercaseHexadecimalCharacters() {
        assertThat(hash("{}")).matches("[0-9a-f]{64}");
    }

    @Test
    void identicalContentProducesIdenticalHashes() {
        assertThat(hash("{\"text\":\"ação\"}")).isEqualTo(hash("{\"text\":\"ação\"}"));
    }

    @Test
    void changingAnyIncludedFieldChangesTheHash() {
        var timestamp = GenesisBlockFactory.TIMESTAMP;
        var data = json("{\"value\":1}");
        var previous = GenesisBlockFactory.PREVIOUS_HASH;
        assertThat(List.of(
                hashes.generate(1, timestamp, data, previous),
                hashes.generate(2, timestamp, data, previous),
                hashes.generate(1, timestamp.plusNanos(1), data, previous),
                hashes.generate(1, timestamp, json("{\"value\":2}"), previous),
                hashes.generate(1, timestamp, data, "1".repeat(64))))
                .doesNotHaveDuplicates();
    }

    @Test
    void objectPropertyOrderDoesNotChangeHash() {
        assertThat(hash("{\"a\":1,\"b\":2}")).isEqualTo(hash("{\"b\":2,\"a\":1}"));
    }

    @Test
    void sortsNestedObjectsIncludingObjectsInsideArrays() {
        assertThat(hash("{\"outer\":{\"b\":2,\"a\":[{\"z\":0,\"x\":1},null]}}"))
                .isEqualTo(hash("{\"outer\":{\"a\":[{\"x\":1,\"z\":0},null],\"b\":2}}"));
    }

    @Test
    void preservesArrayOrder() {
        assertThat(hash("{\"values\":[1,2]}")).isNotEqualTo(hash("{\"values\":[2,1]}"));
    }

    @Test
    void equivalentNumbersHaveTheSameRepresentation() {
        assertThat(hash("{\"a\":1,\"b\":0}")).isEqualTo(hash("{\"b\":-0.0,\"a\":1.00e0}"));
    }

    @Test
    void distinguishesJsonTypesAndEscapesStringBoundaries() {
        assertThat(hash("{\"value\":1}")).isNotEqualTo(hash("{\"value\":\"1\"}"));
        assertThat(hash("{\"value\":\"a,b:c\\\"\"}")).isNotEqualTo(hash("{\"value\":\"a,b:c\"}"));
        assertThat(hash("{\"value\":null}")).isNotEqualTo(hash("{\"value\":\"null\"}"));
    }

    @Test
    void rejectsNonJsonAndNonFiniteValues() {
        for (var invalid : List.of(DoubleNode.valueOf(Double.NaN),
                DoubleNode.valueOf(Double.POSITIVE_INFINITY),
                JsonNodeFactory.instance.pojoNode(new StringBuilder("mutável")),
                JsonNodeFactory.instance.binaryNode(new byte[]{1, 2}),
                JsonNodeFactory.instance.missingNode())) {
            var nested = JsonNodeFactory.instance.objectNode().set("value", invalid);
            assertThatIllegalArgumentException().isThrownBy(() -> hashes.generate(1,
                    GenesisBlockFactory.TIMESTAMP, nested, GenesisBlockFactory.PREVIOUS_HASH));
            assertThatIllegalArgumentException().isThrownBy(() -> new Block(1,
                    GenesisBlockFactory.TIMESTAMP, nested, GenesisBlockFactory.PREVIOUS_HASH, "0".repeat(64)));
        }
    }

}
