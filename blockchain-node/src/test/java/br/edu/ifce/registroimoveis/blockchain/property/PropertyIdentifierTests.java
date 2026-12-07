package br.edu.ifce.registroimoveis.blockchain.property;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;

class PropertyIdentifierTests extends PropertyTestSupport {
    @ParameterizedTest
    @ValueSource(strings = {"A/B", "A\\B", "A B", "A%B", "A?B", "A#B", "ÁBC", "i\u0301mv", "A\tB", "ＡＢＣ"})
    void incompatibleIdentifierIsRejectedConsistentlyWithoutChangingTheChain(String id) {
        var before = blockchain.chain();
        assertInvalid(() -> service.prepareRegistration(new RegisterPropertyRequest(id, "Rua A", "Maria")));
        assertInvalid(() -> service.prepareTransfer(new TransferPropertyRequest(id, "João")));
        assertInvalid(() -> service.history(id));
        assertThat(blockchain.chain()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMV001", "IMV-001", "IMV_001", "CASA123", " imv-001 "})
    void compatibleIdentifierCanBeRegisteredTransferredAndQueried(String id) {
        service.registerLocal(new RegisterPropertyRequest(id, "Avenida São João", "José Silva"));
        service.transferLocal(new TransferPropertyRequest(id, "João Santos"));
        assertThat(service.history(id)).hasSize(2);
        assertThat(service.list().getFirst().proprietario()).isEqualTo("João Santos");
        assertThat(service.list().getFirst().endereco()).isEqualTo("Avenida São João");
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @Test
    void reconstructionRejectsIncompatibleIdentifierEvenWithStructurallyValidHashes() {
        var candidate = blockchain.createCandidate(json("{\"operacao\":\"CADASTRO\",\"imovelId\":\"A/B\",\"endereco\":\"Rua A\",\"proprietario\":\"Maria\"}"));
        blockchain.addBlock(candidate);
        assertThat(blockchain.validate().valid()).isTrue();
        assertThatThrownBy(service::list).isInstanceOfSatisfying(PropertyDomainException.class,
                error -> assertThat(error.code()).isEqualTo(PropertyDomainException.Code.SEMANTIC_INCONSISTENCY));
    }

    private void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(PropertyDomainException.class,
                error -> assertThat(error.code()).isEqualTo(PropertyDomainException.Code.INVALID_INPUT));
    }
}
