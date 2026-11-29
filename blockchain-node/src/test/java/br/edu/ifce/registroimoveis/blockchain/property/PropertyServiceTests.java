package br.edu.ifce.registroimoveis.blockchain.property;

import br.edu.ifce.registroimoveis.blockchain.core.Block;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PropertyServiceTests extends PropertyTestSupport {
    @Test
    void registrationAppendsOneBlockWithNormalizedPortugueseFieldsAndOfficialTimestamp() {
        var genesisBlock = blockchain.lastBlock();
        var property = service.registerLocal(new RegisterPropertyRequest(" imv001 ", " Rua A, 100 ", " Maria Silva "));
        var block = blockchain.lastBlock();
        assertThat(blockchain.size()).isEqualTo(2);
        assertThat(blockchain.chain().getFirst()).isEqualTo(genesisBlock);
        assertThat(block.index()).isEqualTo(1);
        assertThat(block.previousHash()).isEqualTo(genesisBlock.hash());
        assertThat(block.data()).isEqualTo(json("{\"operacao\":\"CADASTRO\",\"imovelId\":\"IMV001\",\"endereco\":\"Rua A, 100\",\"proprietario\":\"Maria Silva\"}"));
        assertThat(property).isEqualTo(new Property("IMV001", "Rua A, 100", "Maria Silva", block.timestamp()));
        assertThat(service.list()).containsExactly(property);
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("invalidRegistrations")
    void invalidRegistrationNeverChangesTheChain(RegisterPropertyRequest request) {
        assertRejected(INVALID_INPUT, () -> service.registerLocal(request));
    }

    static Stream<RegisterPropertyRequest> invalidRegistrations() {
        var requests = new java.util.ArrayList<RegisterPropertyRequest>();
        requests.add(null);
        for (String invalid : new String[]{null, "", "  \t\n ", "\u00a0\u2003"}) {
            requests.add(new RegisterPropertyRequest(invalid, "Rua A", "Maria"));
            requests.add(new RegisterPropertyRequest("IMV001", invalid, "Maria"));
            requests.add(new RegisterPropertyRequest("IMV001", "Rua A", invalid));
        }
        return requests.stream();
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMV001", "imv001", "  ImV001  ", "\u00a0imv001\u2003"})
    void duplicateAndEquivalentIdentifiersAreRejected(String duplicate) {
        service.registerLocal(registration("IMV001", "Maria"));
        assertRejected(DUPLICATE_PROPERTY, () -> service.registerLocal(registration(duplicate, "João")));
    }

    @Test
    void unicodeNormalizationAndWhitespaceRulesAreConsistentAcrossAllOperations() {
        service.registerLocal(new RegisterPropertyRequest(" i\u0301mv  01 ", " Rua  A,\t100 ", " Jose\u0301   Silva "));
        assertThat(service.list().getFirst().imovelId()).isEqualTo("ÍMV 01");
        assertThat(service.list().getFirst().endereco()).isEqualTo("Rua A, 100");
        assertThat(service.list().getFirst().proprietario()).isEqualTo("José Silva");
        assertRejected(DUPLICATE_PROPERTY, () -> service.registerLocal(registration("ÍMV 01", "Ana")));
        assertRejected(SAME_OWNER, () -> service.transferLocal(new TransferPropertyRequest("íMv 01", " JOSÉ\u00a0SILVA ")));
        service.transferLocal(new TransferPropertyRequest("ÍMV 01", "Ana"));
        assertThat(service.history(" i\u0301mv 01 ")).hasSize(2);
    }

    @Test
    void preparationOfBothOperationTypesDoesNotModifyTheChain() {
        var before = blockchain.chain();
        var registration = service.prepareRegistration(registration("IMV001", "Maria"));
        assertThat(blockchain.chain()).isEqualTo(before);
        assertThat(service.list()).isEmpty();
        service.includeLocal(registration);
        before = blockchain.chain();
        var transfer = service.prepareTransfer(new TransferPropertyRequest("IMV001", "João"));
        assertThat(blockchain.chain()).isEqualTo(before);
        assertThat(service.list().getFirst().proprietario()).isEqualTo("Maria");
        assertThat(transfer.data().path("proprietarioAnterior").textValue()).isEqualTo("Maria");
    }

    @Test
    void genesisOnlyChainHasNoProperties() {
        assertThat(service.list()).isEmpty();
        assertThat(reconstructor.reconstruct(blockchain.chain()).history()).isEmpty();
    }

    @Test
    void listingPreservesRegistrationOrderAndOneRecordPerProperty() {
        var first = service.registerLocal(registration("Z", "Maria"));
        var second = service.registerLocal(registration("A", "José"));
        service.transferLocal(new TransferPropertyRequest("Z", "João"));
        service.transferLocal(new TransferPropertyRequest("Z", "Ana"));
        assertThat(service.list()).containsExactly(
                new Property("Z", first.endereco(), "Ana", first.dataCadastro()), second);
        assertThat(service.list()).extracting(Property::imovelId).containsExactly("Z", "A");
    }

    @Test
    void newQueryComponentsRebuildTheSameStateWithoutStoredPropertyCollections() {
        service.registerLocal(registration("IMV001", "Maria"));
        service.transferLocal(new TransferPropertyRequest("IMV001", "João"));
        var newReconstructor = new PropertyStateReconstructor(new br.edu.ifce.registroimoveis.blockchain.core.BlockchainValidator(hashes, genesis));
        var newService = new PropertyService(blockchain, newReconstructor);
        assertThat(newService.list()).isEqualTo(service.list());
        assertThat(newService.history("IMV001")).isEqualTo(service.history("IMV001"));
        assertThat(newReconstructor.reconstruct(blockchain.chain())).isEqualTo(reconstructor.reconstruct(blockchain.chain()));
    }

    @Test
    void transferObtainsThePreviousOwnerAndPreservesAddressAndRegistrationTimestamp() {
        var original = service.registerLocal(registration("IMV001", "Maria Silva"));
        var before = blockchain.chain();
        var transferred = service.transferLocal(new TransferPropertyRequest("imv001", " João Santos "));
        var block = blockchain.lastBlock();
        assertThat(blockchain.size()).isEqualTo(3);
        assertThat(block.data()).isEqualTo(json("{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Maria Silva\",\"novoProprietario\":\"João Santos\"}"));
        assertThat(transferred).isEqualTo(new Property("IMV001", original.endereco(), "João Santos", original.dataCadastro()));
        assertThat(blockchain.chain().subList(0, before.size())).isEqualTo(before);
        assertThat(service.list()).containsExactly(transferred);
        assertThat(block.data().has("endereco")).isFalse();
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n", "\u00a0"})
    void invalidNewOwnerNeverChangesTheChain(String owner) {
        service.registerLocal(registration("IMV001", "Maria"));
        assertRejected(INVALID_INPUT, () -> service.transferLocal(new TransferPropertyRequest("IMV001", owner)));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\u00a0"})
    void invalidIdentifierIsRejectedForTransfersAndHistory(String identifier) {
        assertRejected(INVALID_INPUT, () -> service.transferLocal(new TransferPropertyRequest(identifier, "João")));
        assertRejected(INVALID_INPUT, () -> service.history(identifier));
    }

    @Test
    void nullTransferRequestIsRejected() {
        assertRejected(INVALID_INPUT, () -> service.transferLocal(null));
    }

    @Test
    void transferringOrRequestingHistoryOfMissingPropertyReturnsDomainError() {
        assertRejected(PROPERTY_NOT_FOUND, () -> service.transferLocal(new TransferPropertyRequest("IMV001", "João")));
        assertRejected(PROPERTY_NOT_FOUND, () -> service.history("IMV001"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Maria Silva", "maria silva", " MARIA   SILVA ", "Maria\u00a0Silva"})
    void transferToEquivalentOwnerIsRejected(String owner) {
        service.registerLocal(registration("IMV001", "Maria Silva"));
        assertRejected(SAME_OWNER, () -> service.transferLocal(new TransferPropertyRequest("IMV001", owner)));
    }

    @Test
    void accentsRemainSignificantInOwnerComparison() {
        service.registerLocal(registration("IMV001", "José"));
        service.transferLocal(new TransferPropertyRequest("IMV001", "Jose"));
        assertThat(service.list().getFirst().proprietario()).isEqualTo("Jose");
    }

    @Test
    void initialHistoryContainsTheRegistrationAndItsBlockMetadata() {
        service.registerLocal(registration("IMV001", "Maria"));
        var block = blockchain.lastBlock();
        assertThat(service.history("IMV001")).containsExactly(new PropertyHistoryEntry(
                "IMV001", OperationType.CADASTRO, null, "Maria", block.timestamp(), block.index(), block.hash()));
    }

    @Test
    void successiveTransfersKeepAllPreviousBlocksAndAChronologicalIsolatedHistory() {
        service.registerLocal(registration("IMV001", "Maria"));
        var registrationBlock = blockchain.lastBlock();
        service.registerLocal(registration("OUTRO", "Outra pessoa"));
        service.transferLocal(new TransferPropertyRequest("IMV001", "João"));
        var firstTransfer = blockchain.lastBlock();
        var before = blockchain.chain();
        service.transferLocal(new TransferPropertyRequest("IMV001", "Ana"));
        var secondTransfer = blockchain.lastBlock();
        assertThat(blockchain.chain().subList(0, before.size())).isEqualTo(before);
        var history = service.history("imv001");
        assertThat(history).extracting(PropertyHistoryEntry::proprietarioResultante).containsExactly("Maria", "João", "Ana");
        assertThat(history).extracting(PropertyHistoryEntry::proprietarioAnterior).containsExactly(null, "Maria", "João");
        assertThat(history).extracting(PropertyHistoryEntry::operacao)
                .containsExactly(OperationType.CADASTRO, OperationType.TRANSFERENCIA, OperationType.TRANSFERENCIA);
        var blocks = List.of(registrationBlock, firstTransfer, secondTransfer);
        for (int i = 0; i < history.size(); i++) {
            assertThat(history.get(i).dataHora()).isEqualTo(blocks.get(i).timestamp());
            assertThat(history.get(i).indiceBloco()).isEqualTo(blocks.get(i).index());
            assertThat(history.get(i).hashBloco()).isEqualTo(blocks.get(i).hash());
        }
        assertThat(service.history("OUTRO")).hasSize(1);
    }

    @Test
    void queriesReturnProtectedSnapshots() {
        service.registerLocal(registration("IMV001", "Maria"));
        var before = blockchain.chain();
        var properties = service.list();
        var history = service.history("IMV001");
        var state = reconstructor.reconstruct(before);
        assertThatThrownBy(properties::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(history::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> state.properties().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> state.history().clear()).isInstanceOf(UnsupportedOperationException.class);
        ((com.fasterxml.jackson.databind.node.ObjectNode) before.getLast().data()).put("proprietario", "Adulterado");
        service.transferLocal(new TransferPropertyRequest("IMV001", "João"));
        assertThat(properties.getFirst().proprietario()).isEqualTo("Maria");
        assertThat(history).hasSize(1);
        assertThat(blockchain.chain().subList(0, before.size())).isEqualTo(before);
        assertThat(service.list().getFirst().proprietario()).isEqualTo("João");
    }

    @Test
    void obsoleteRegistrationAndTransferCandidatesAreRejected() {
        var registration = service.prepareRegistration(registration("IMV001", "Maria"));
        service.registerLocal(registration("OUTRO", "Ana"));
        assertRejected(OPERATION_CONFLICT, () -> service.includeLocal(registration));
        service.registerLocal(registration("IMV001", "Maria"));
        var transfer = service.prepareTransfer(new TransferPropertyRequest("IMV001", "João"));
        service.transferLocal(new TransferPropertyRequest("IMV001", "Ana"));
        assertRejected(OPERATION_CONFLICT, () -> service.includeLocal(transfer));
        assertThat(service.list().getLast().proprietario()).isEqualTo("Ana");
    }

    @Test
    void localInclusionRevalidatesSemanticRulesInsteadOfTrustingCaller() {
        service.registerLocal(registration("IMV001", "Maria"));
        var candidate = blockchain.createCandidate(json("{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Falso\",\"novoProprietario\":\"João\"}"));
        assertRejected(SEMANTIC_INCONSISTENCY, () -> service.includeLocal(candidate));
    }

    @Test
    void nullAndStructurallyCorruptCandidatesAreRejected() {
        assertRejected(INVALID_INPUT, () -> service.includeLocal(null));
        var candidate = service.prepareRegistration(registration("IMV001", "Maria"));
        var corrupt = new Block(candidate.index(), candidate.timestamp(), candidate.data(), candidate.previousHash(), "f".repeat(64));
        assertRejected(STRUCTURAL_INTEGRITY, () -> service.includeLocal(corrupt));
    }

    @Test
    void producesARealRegistrationTwoTransfersListingHistoryAndValidationExample() throws Exception {
        service.registerLocal(registration("IMV001", "Maria Silva"));
        service.transferLocal(new TransferPropertyRequest("IMV001", "João Santos"));
        service.transferLocal(new TransferPropertyRequest("IMV001", "Ana Costa"));
        assertThat(service.list().getFirst().proprietario()).isEqualTo("Ana Costa");
        assertThat(service.history("IMV001")).hasSize(3);
        assertThat(blockchain.validate().valid()).isTrue();
        System.out.println("EXEMPLO_IMOBILIARIO_BLOCOS=" + mapper.writeValueAsString(blockchain.chain().subList(1, 4)));
        System.out.println("EXEMPLO_IMOBILIARIO_LISTAGEM=" + mapper.writeValueAsString(service.list()));
        System.out.println("EXEMPLO_IMOBILIARIO_HISTORICO=" + mapper.writeValueAsString(service.history("IMV001")));
        System.out.println("EXEMPLO_IMOBILIARIO_VALIDACAO=" + mapper.writeValueAsString(blockchain.validate()));
    }
}
