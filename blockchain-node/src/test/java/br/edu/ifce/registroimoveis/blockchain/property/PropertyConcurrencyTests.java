package br.edu.ifce.registroimoveis.blockchain.property;

import br.edu.ifce.registroimoveis.blockchain.core.Block;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException.Code.*;
import static org.assertj.core.api.Assertions.assertThat;

class PropertyConcurrencyTests extends PropertyTestSupport {
    @Test
    void concurrentRegistrationsFromDifferentServicesCannotDuplicateAnIdentifier() throws Exception {
        var secondService = new PropertyService(blockchain, new PropertyStateReconstructor(validator));
        var results = concurrently(
                () -> registerOrReject(service, " imv001 "),
                () -> registerOrReject(secondService, "IMV001"));
        assertThat(results).containsExactlyInAnyOrder("ACEITO", DUPLICATE_PROPERTY.name());
        assertThat(blockchain.size()).isEqualTo(2);
        assertThat(service.list()).hasSize(1);
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @Test
    void concurrentLocalTransfersReevaluateCurrentOwnerBeforeAppending() throws Exception {
        service.registerLocal(registration("IMV001", "Maria"));
        var secondService = new PropertyService(blockchain, new PropertyStateReconstructor(validator));
        concurrently(
                () -> service.transferLocal(new TransferPropertyRequest("IMV001", "João")).proprietario(),
                () -> secondService.transferLocal(new TransferPropertyRequest("IMV001", "Ana")).proprietario());
        var history = service.history("IMV001");
        assertThat(history).hasSize(3);
        assertThat(history.get(1).proprietarioAnterior()).isEqualTo("Maria");
        assertThat(history.get(2).proprietarioAnterior()).isEqualTo(history.get(1).proprietarioResultante());
        assertThat(history.subList(1, 3)).extracting(PropertyHistoryEntry::proprietarioResultante)
                .containsExactlyInAnyOrder("João", "Ana");
        assertThat(service.list().getFirst().proprietario()).isEqualTo(history.getLast().proprietarioResultante());
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @Test
    void conflictingPreparedTransfersAcceptOnlyOneCandidate() throws Exception {
        service.registerLocal(registration("IMV001", "Maria"));
        var first = service.prepareTransfer(new TransferPropertyRequest("IMV001", "João"));
        var second = service.prepareTransfer(new TransferPropertyRequest("IMV001", "Ana"));
        var results = concurrently(() -> includeOrReject(first), () -> includeOrReject(second));
        assertThat(results).containsExactlyInAnyOrder("ACEITO", OPERATION_CONFLICT.name());
        assertThat(blockchain.size()).isEqualTo(3);
        assertThat(service.history("IMV001")).hasSize(2);
        assertThat(service.history("IMV001").getLast().proprietarioAnterior()).isEqualTo("Maria");
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @Test
    void conflictingPreparedRegistrationsAcceptOnlyOneCandidate() throws Exception {
        var first = service.prepareRegistration(registration("IMV001", "Maria"));
        var second = service.prepareRegistration(registration("imv001", "Ana"));
        var results = concurrently(() -> includeOrReject(first), () -> includeOrReject(second));
        assertThat(results).containsExactlyInAnyOrder("ACEITO", OPERATION_CONFLICT.name());
        assertThat(service.list()).hasSize(1);
        assertThat(service.history("IMV001")).hasSize(1);
        assertThat(blockchain.validate().valid()).isTrue();
    }

    private String registerOrReject(PropertyService target, String id) {
        try {
            target.registerLocal(registration(id, "Maria"));
            return "ACEITO";
        } catch (PropertyDomainException exception) {
            return exception.code().name();
        }
    }

    private String includeOrReject(Block candidate) {
        try {
            service.includeLocal(candidate);
            return "ACEITO";
        } catch (PropertyDomainException exception) {
            return exception.code().name();
        }
    }

    private List<String> concurrently(Callable<String> first, Callable<String> second) throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var tasks = List.of(first, second).stream().map(task -> executor.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) { throw new AssertionError("Início concorrente não liberado."); }
                return task.call();
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(tasks.get(0).get(10, TimeUnit.SECONDS), tasks.get(1).get(10, TimeUnit.SECONDS));
        }
    }
}
