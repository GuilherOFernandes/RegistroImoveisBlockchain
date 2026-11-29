package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BlockchainServiceTests extends CoreTestSupport {
    @Test
    void genesisUsesFixedContentAndTheSameHashFunction() throws Exception {
        var block = genesis.create();
        assertThat(block.index()).isZero();
        assertThat(block.timestamp()).isEqualTo(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(block.previousHash()).isEqualTo("0".repeat(64));
        assertThat(block.data()).isEqualTo(json("{\"description\":\"Registro de Imóveis com Blockchain\",\"type\":\"GENESIS\"}"));
        assertThat(block.hash()).isEqualTo(hashes.generate(block.index(), block.timestamp(), block.data(), block.previousHash()));
        // Vetor fixo calculado independentemente a partir dos bytes UTF-8 do JSON canônico.
        assertThat(block.hash()).isEqualTo("c9c8fade2a1656a915ddfc2cedaed79696bf6057349a124659c63adbfcdf39c5");
        System.out.println("Exemplo real de bloco: " + mapper.writeValueAsString(block));
    }

    @Test
    void independentServicesHaveIdenticalGenesisBlocks() {
        assertThat(newChain().lastBlock()).isEqualTo(newChain().lastBlock());
    }

    @Test
    void newlyInitializedChainIsValid() {
        var service = newChain();
        assertThat(service.size()).isEqualTo(1);
        assertThat(service.validate().valid()).isTrue();
    }

    @Test
    void candidateUsesNextIndexAndPreviousHashWithoutChangingChain() {
        var service = newChain();
        var before = service.chain();
        var candidate = service.createCandidate(json("{\"type\":\"EXEMPLO\"}"));
        assertThat(candidate.index()).isEqualTo(1);
        assertThat(candidate.previousHash()).isEqualTo(service.lastBlock().hash());
        assertThat(candidate.hash()).isEqualTo(hashes.generate(1, candidate.timestamp(), candidate.data(), candidate.previousHash()));
        assertThat(service.chain()).isEqualTo(before);
        assertThat(service.lastBlock()).isEqualTo(genesis.create());
    }

    @Test
    void successiveInclusionsMaintainAValidChain() {
        var service = newChain();
        for (int index = 1; index <= 10; index++) {
            var candidate = service.createCandidate(json("{\"value\":" + index + "}"));
            service.addBlock(candidate);
            assertThat(service.lastBlock()).isEqualTo(candidate);
            assertThat(service.size()).isEqualTo(index + 1);
            assertThat(service.validate().valid()).isTrue();
        }
    }

    @Test
    void rejectsStaleCandidatesWithoutChangingChain() {
        var service = newChain();
        var first = service.createCandidate(json("{\"value\":1}"));
        var stale = service.createCandidate(json("{\"value\":2}"));
        service.addBlock(first);
        var before = service.chain();
        assertThatIllegalArgumentException().isThrownBy(() -> service.addBlock(stale)).withMessageContaining("Bloco rejeitado");
        assertThat(service.chain()).isEqualTo(before);
    }

    @Test
    void rejectsInvalidHashAndNullCandidate() {
        var service = newChain();
        var candidate = service.createCandidate(json("{}"));
        var invalid = new Block(candidate.index(), candidate.timestamp(), candidate.data(), candidate.previousHash(), "f".repeat(64));
        assertThatIllegalArgumentException().isThrownBy(() -> service.addBlock(invalid));
        assertThatIllegalArgumentException().isThrownBy(() -> service.addBlock(null));
        assertThat(service.size()).isEqualTo(1);
    }

    @Test
    void chainSnapshotCannotModifyInternalStorageOrChangeAfterAnAppend() {
        var service = newChain();
        var snapshot = service.chain();
        assertThatThrownBy(snapshot::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.add(genesis.create())).isInstanceOf(UnsupportedOperationException.class);
        service.addBlock(service.createCandidate(json("{}")));
        assertThat(snapshot).containsExactly(genesis.create());
        assertThat(service.size()).isEqualTo(2);
    }

    @Test
    void blockProtectsNestedObjectsAndArraysOnInputAndOutput() {
        var service = newChain();
        var source = (ObjectNode) json("{\"nested\":{\"items\":[{\"value\":1}]}}");
        var candidate = service.createCandidate(source);
        var originalData = candidate.data();
        ((ObjectNode) source.path("nested").path("items").get(0)).put("value", 2);
        service.addBlock(candidate);
        ((ObjectNode) candidate.data().path("nested").path("items").get(0)).put("value", 3);
        ((ObjectNode) service.lastBlock().data()).put("extra", true);
        ((ObjectNode) service.chain().getLast().data()).removeAll();
        assertThat(service.lastBlock().data()).isEqualTo(originalData);
        assertThat(service.lastBlock().data().path("nested").path("items").get(0).path("value").intValue()).isEqualTo(1);
        assertThat(service.validate().valid()).isTrue();
    }

    @Test
    void directBlockConstructionAlsoCopiesInput() {
        var source = (ObjectNode) json("{\"value\":1}");
        var block = signed(1, GenesisBlockFactory.TIMESTAMP, source, genesis.create().hash());
        var originalData = block.data();
        source.put("value", 99);
        assertThat(block.data()).isEqualTo(originalData);
        assertThat(block.data().path("value").intValue()).isEqualTo(1);
    }

    @Test
    void blockCanRoundTripThroughJsonWithoutChangingHash() throws Exception {
        var block = signed(1, GenesisBlockFactory.TIMESTAMP.plusNanos(123),
                json("{\"nested\":{\"precise\":0.1234567890123456789,\"array\":[true,null,\"ação\"]}}"), genesis.create().hash());
        var restored = mapper.readValue(mapper.writeValueAsBytes(block), Block.class);
        assertThat(restored).isEqualTo(block);
        assertThat(hashes.generate(restored.index(), restored.timestamp(), restored.data(), restored.previousHash())).isEqualTo(block.hash());
    }

    @Test
    void missingCandidateDataIsRejected() {
        var service = newChain();
        assertThatIllegalArgumentException().isThrownBy(() -> service.createCandidate(null));
        assertThatIllegalArgumentException().isThrownBy(() -> service.createCandidate(json("null")));
        assertThat(service.size()).isEqualTo(1);
    }

    @Test
    void jsonWithoutARequiredIndexOrWithNullIndexIsRejected() {
        assertThatThrownBy(() -> mapper.readValue("{}", Block.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
        assertThatThrownBy(() -> mapper.readValue("{\"index\":null}", Block.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }

    @Test
    void simultaneousInclusionsOfConflictingCandidatesAcceptOnlyOne() throws Exception {
        var service = newChain();
        var first = service.createCandidate(json("{\"value\":1}"));
        var second = service.createCandidate(json("{\"value\":2}"));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Callable<Boolean>> tasks = List.of(() -> tryAppend(service, first, start), () -> tryAppend(service, second, start));
            var futures = tasks.stream().map(executor::submit).toList();
            start.countDown();
            int accepted = 0;
            for (var future : futures) {
                if (future.get(10, TimeUnit.SECONDS)) { accepted++; }
            }
            assertThat(accepted).isEqualTo(1);
        }
        assertThat(service.size()).isEqualTo(2);
        assertThat(service.validate().valid()).isTrue();
    }

    @Test
    void concurrentWritersCanRetryWithoutDuplicateIndicesOrBrokenLinks() throws Exception {
        var service = newChain();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var futures = new ArrayList<java.util.concurrent.Future<?>>();
            for (int value = 0; value < 20; value++) {
                var data = json("{\"value\":" + value + "}");
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int attempt = 0; attempt < 100; attempt++) {
                        var candidate = service.createCandidate(data);
                        try {
                            service.addBlock(candidate);
                            return null;
                        } catch (IllegalArgumentException staleCandidate) {
                            // Outro escritor avançou a cadeia; cria um candidato para o novo último bloco.
                        }
                    }
                    throw new AssertionError("Não foi possível incluir o bloco após 100 tentativas.");
                }));
            }
            start.countDown();
            for (var future : futures) { future.get(10, TimeUnit.SECONDS); }
        }
        assertThat(service.size()).isEqualTo(21);
        assertThat(service.chain()).extracting(Block::index).doesNotHaveDuplicates();
        assertThat(service.validate().valid()).isTrue();
    }

    private boolean tryAppend(BlockchainService service, Block candidate, CountDownLatch start) throws InterruptedException {
        start.await();
        try {
            service.addBlock(candidate);
            return true;
        } catch (IllegalArgumentException rejected) {
            return false;
        }
    }
}
