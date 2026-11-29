package br.edu.ifce.registroimoveis.blockchain.property;

import br.edu.ifce.registroimoveis.blockchain.core.Block;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException.Code.*;
import static org.assertj.core.api.Assertions.assertThat;

class PropertyStateReconstructorTests extends PropertyTestSupport {
    @ParameterizedTest
    @MethodSource("malformedOperations")
    void structurallyValidButUnknownOrMalformedOperationsNeverProducePartialResults(String data) {
        service.registerLocal(registration("IMV001", "Maria"));
        blockchain.addBlock(blockchain.createCandidate(json(data)));
        assertThat(blockchain.validate().valid()).isTrue();
        assertRejected(SEMANTIC_INCONSISTENCY, service::list);
        assertRejected(SEMANTIC_INCONSISTENCY, () -> service.history("IMV001"));
        assertRejected(SEMANTIC_INCONSISTENCY, () -> service.prepareRegistration(registration("OUTRO", "Ana")));
        assertRejected(SEMANTIC_INCONSISTENCY, () -> service.prepareTransfer(new TransferPropertyRequest("IMV001", "Ana")));
    }

    static Stream<String> malformedOperations() {
        return Stream.of(
                "{}", "[]", "\"CADASTRO\"",
                "{\"operacao\":null}", "{\"operacao\":42}", "{\"operacao\":\"EXCLUSAO\"}",
                "{\"operacao\":\"cadastro\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"endereco\":null,\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"endereco\":17,\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"endereco\":\" \",\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":null,\"endereco\":\"Rua\",\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":123,\"endereco\":\"Rua\",\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\" \",\"endereco\":\"Rua\",\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"endereco\":\"Rua\",\"proprietario\":null}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"endereco\":\"Rua\",\"proprietario\":{}}",
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\"OUTRO\",\"endereco\":\"Rua\",\"proprietario\":\" \",\"extra\":true}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"novoProprietario\":\"Ana\"}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Maria\",\"novoProprietario\":null}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":42,\"novoProprietario\":\"Ana\"}");
    }

    @ParameterizedTest
    @MethodSource("inconsistentOperations")
    void semanticInconsistencyIsDetectedEvenWithValidHashes(String operation) {
        service.registerLocal(registration("IMV001", "Maria"));
        blockchain.addBlock(blockchain.createCandidate(json(operation)));
        assertThat(blockchain.validate().valid()).isTrue();
        var before = blockchain.chain();
        assertRejected(SEMANTIC_INCONSISTENCY, () -> reconstructor.reconstruct(before));
        assertThat(blockchain.chain()).isEqualTo(before);
    }

    static Stream<String> inconsistentOperations() {
        return Stream.of(
                "{\"operacao\":\"CADASTRO\",\"imovelId\":\" imv001 \",\"endereco\":\"Outra Rua\",\"proprietario\":\"Ana\"}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"AUSENTE\",\"proprietarioAnterior\":\"Maria\",\"novoProprietario\":\"Ana\"}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Outro\",\"novoProprietario\":\"Ana\"}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Maria\",\"novoProprietario\":\" MARIA \",\"extra\":true}",
                "{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Maria\",\"novoProprietario\":\" maria \"}");
    }

    @Test
    void aTransferBeforeRegistrationIsRejected() {
        blockchain.addBlock(blockchain.createCandidate(json("{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Maria\",\"novoProprietario\":\"João\"}")));
        assertRejected(SEMANTIC_INCONSISTENCY, service::list);
    }

    @Test
    void structurallyCorruptExternalChainHasADistinctDomainError() {
        service.registerLocal(registration("IMV001", "Maria"));
        var chain = new ArrayList<>(blockchain.chain());
        var block = chain.getLast();
        chain.set(1, new Block(block.index(), block.timestamp(), block.data(), block.previousHash(), "f".repeat(64)));
        assertRejected(STRUCTURAL_INTEGRITY, () -> reconstructor.reconstruct(chain));
    }

    @Test
    void nullAndEmptyChainsAreStructuralErrors() {
        assertRejected(STRUCTURAL_INTEGRITY, () -> reconstructor.reconstruct(null));
        assertRejected(STRUCTURAL_INTEGRITY, () -> reconstructor.reconstruct(List.of()));
    }

    @Test
    void replayNormalizesFieldsWithoutChangingStoredBlocks() {
        blockchain.addBlock(blockchain.createCandidate(json("{\"operacao\":\"CADASTRO\",\"imovelId\":\" imv001 \",\"endereco\":\" Rua A \",\"proprietario\":\" Maria  Silva \"}")));
        var before = blockchain.chain();
        assertThat(service.list().getFirst().proprietario()).isEqualTo("Maria Silva");
        assertThat(service.list().getFirst().imovelId()).isEqualTo("IMV001");
        assertThat(blockchain.chain()).isEqualTo(before);
        assertThat(blockchain.lastBlock().data().path("imovelId").textValue()).isEqualTo(" imv001 ");
    }

    @Test
    void domainInclusionRejectsUnknownOperationsWithoutAppendingThem() {
        var candidate = blockchain.createCandidate(json("{\"operacao\":\"EXCLUSAO\"}"));
        assertRejected(SEMANTIC_INCONSISTENCY, () -> service.includeLocal(candidate));
    }
}
