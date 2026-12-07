package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import br.edu.ifce.registroimoveis.blockchain.core.Block;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException;
import br.edu.ifce.registroimoveis.blockchain.property.TransferPropertyRequest;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MajorityProtocolTests extends ClusterFixture {
    @Test
    void registrationAndTransferConfirmIdenticalBlocksOnAllThreeNodes() {
        var registration = majority.register(registration("IMV001"));
        assertThat(registration.bloco().index()).isEqualTo(1);
        assertThat(registration.propostaId()).isEqualTo(registration.bloco().hash());
        var transfer = majority.transfer(new TransferPropertyRequest("IMV001", "João"));
        assertThat(transfer.bloco().index()).isEqualTo(2);
        assertThat(transfer.imovel().proprietario()).isEqualTo("João");
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).isEqualTo(second.chain.chain());
        assertThat(first.properties.history("IMV001")).isEqualTo(coordinator.properties.history("IMV001"));
        assertThat(coordinator.chain.validate().valid()).isTrue();
        assertThat(coordinator.store.status(transfer.propostaId()).state()).isEqualTo(ProposalState.CONFIRMED);
    }

    @Test
    void oneAvailableReplicaIsSufficientButCoordinatorAloneIsNot() {
        offline.add(secondUrl);
        majority.register(registration("IMV001"));
        majority.transfer(new TransferPropertyRequest("IMV001", "João"));
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
        assertThat(second.chain.size()).isEqualTo(1);
        offline.add(firstUrl);
        var before = coordinator.chain.chain();
        assertCode("SEM_MAIORIA", () -> majority.register(registration("IMV002")));
        assertThat(coordinator.chain.chain()).isEqualTo(before);
    }

    @Test
    void preparedCandidateIsInvisibleAndCanBeCancelledBeforeDecision() {
        var proposal = candidate("IMV001");
        coordinator.store.prepare(proposal);
        first.protocol.prepare(proposal);
        assertThat(first.chain.size()).isEqualTo(1);
        assertThat(first.properties.list()).isEmpty();
        assertThatThrownBy(() -> first.properties.history("IMV001")).isInstanceOf(PropertyDomainException.class);
        assertThat(first.chain.validate().valid()).isTrue();
        coordinator.store.cancel(proposal, false);
        first.protocol.cancel(proposal);
        assertThat(first.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.confirm(proposal));
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.prepare(proposal));
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test
    void repeatedPrepareConfirmAndCancelMessagesAreIdempotent() {
        var result = majority.register(registration("IMV001"));
        var proposal = coordinator.store.proposal(result.propostaId());
        assertThat(first.protocol.prepare(proposal).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(first.protocol.confirm(proposal).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(first.chain.size()).isEqualTo(2);
        var cancel = candidate("IMV002");
        coordinator.store.prepare(cancel);
        coordinator.store.cancel(cancel, false);
        first.protocol.cancel(cancel);
        offline.add(coordinatorUrl);
        assertThat(first.protocol.cancel(cancel).state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(first.chain.size()).isEqualTo(2);
    }

    @Test
    void unrecognizedOrConflictingProposalsCannotBeCommitted() {
        var proposal = candidate("IMV001");
        coordinator.store.prepare(proposal);
        first.protocol.prepare(proposal);
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.prepare(candidate("OUTRO")));
        var reused = new BlockProposal(proposal.proposalId(), UUID.randomUUID().toString(), proposal.block());
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.prepare(reused));
        assertThatThrownBy(() -> first.protocol.confirm(candidate("AUSENTE"))).isInstanceOf(ApiException.class);
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test
    void invalidHashPreviousHashIndexAndSemanticsAreRejected() throws Exception {
        var valid = candidate("IMV001");
        var block = valid.block();
        var invalidHash = new Block(1, block.timestamp(), block.data(), block.previousHash(), "f".repeat(64));
        assertCode("CANDIDATO_INVALIDO", () -> first.protocol.prepare(new BlockProposal(invalidHash.hash(), valid.coordinatorEpoch(), invalidHash)));
        var wrongLink = signed(1, block, "f".repeat(64));
        assertCode("CANDIDATO_INVALIDO", () -> first.protocol.prepare(new BlockProposal(wrongLink.hash(), valid.coordinatorEpoch(), wrongLink)));
        var wrongIndex = signed(2, block, block.previousHash());
        assertCode("CANDIDATO_INVALIDO", () -> first.protocol.prepare(new BlockProposal(wrongIndex.hash(), valid.coordinatorEpoch(), wrongIndex)));
        var data = mapper.readTree("{\"operacao\":\"TRANSFERENCIA\",\"imovelId\":\"IMV001\",\"proprietarioAnterior\":\"Maria\",\"novoProprietario\":\"João\"}");
        var invalid = coordinator.chain.createCandidate(data);
        assertCode("CANDIDATO_INVALIDO", () -> first.protocol.prepare(new BlockProposal(invalid.hash(), valid.coordinatorEpoch(), invalid)));
        assertCode("PROPOSTA_INVALIDA", () -> first.protocol.prepare(new BlockProposal("0".repeat(64), valid.coordinatorEpoch(), block)));
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test
    void outdatedReplicaCannotVoteForAnIncompatibleNextBlock() {
        offline.add(secondUrl);
        majority.register(registration("IMV001"));
        offline.clear();
        offline.add(firstUrl);
        assertCode("SEM_MAIORIA", () -> majority.register(registration("IMV002")));
        assertThat(coordinator.chain.size()).isEqualTo(2);
        assertThat(second.chain.size()).isEqualTo(1);
    }

    @Test
    void lostPreparationResponseIsResolvedThroughStoredProposalStatus() {
        offline.add(secondUrl);
        prepareResponseLost.add(firstUrl);
        var result = majority.register(registration("IMV001"));
        assertThat(result.bloco()).isEqualTo(first.chain.lastBlock());
        verify(peers).proposalStatus(firstUrl, result.propostaId());
    }

    @Test
    void preparationTimeoutWithoutStorageIsCancelledAndNeverBecomesVisible() {
        offline.add(secondUrl);
        prepareBeforeTimeout.add(firstUrl);
        assertCode("SEM_MAIORIA", () -> majority.register(registration("IMV001")));
        assertThat(coordinator.chain.size()).isEqualTo(1);
        assertThat(first.chain.size()).isEqualTo(1);
        var capture = org.mockito.ArgumentCaptor.forClass(BlockProposal.class);
        verify(peers).prepare(eq(firstUrl), capture.capture());
        assertThat(first.store.status(capture.getValue().proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
    }

    @Test
    void unknownCancellationBlocksWritesUntilExplicitResolution() {
        offline.add(secondUrl);
        prepareResponseLost.add(firstUrl);
        statusUnavailable.add(firstUrl);
        doThrow(uncertain()).when(peers).cancel(eq(firstUrl), any());
        var error = assertCode("CANCELAMENTO_PENDENTE", () -> majority.register(registration("IMV001")));
        assertCode("OPERACAO_PENDENTE", () -> majority.register(registration("OUTRO")));
        assertThat(coordinator.store.status(error.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(first.properties.list()).isEmpty();
        doAnswer(call -> first.protocol.cancel(call.getArgument(1))).when(peers).cancel(eq(firstUrl), any());
        assertThat(majority.resolve(error.proposalId()).resolutionRequired()).isFalse();
        statusUnavailable.clear(); prepareResponseLost.clear();
        majority.register(registration("OUTRO"));
        assertThat(coordinator.properties.list()).hasSize(1);
    }

    @Test
    void lostConfirmationResponseIsResolvedWithoutAppendingTwice() {
        offline.add(secondUrl);
        confirmResponseLost.add(firstUrl);
        var result = majority.register(registration("IMV001"));
        assertThat(first.chain.size()).isEqualTo(2);
        assertThat(coordinator.chain.size()).isEqualTo(2);
        assertThat(majority.resolve(result.propostaId()).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(first.chain.size()).isEqualTo(2);
    }

    @Test
    void uncertainCommittedReplicaPreservesDecisionAndBlocksNewWritesUntilResolution() {
        offline.add(secondUrl);
        confirmResponseLost.add(firstUrl);
        // A consulta de estado só falha depois do preparo, simulando perda da resposta de confirmação.
        doThrow(uncertain()).when(peers).proposalStatus(eq(firstUrl), anyString());
        var error = assertCode("RESULTADO_INCERTO", () -> majority.register(registration("IMV001")));
        assertThat(first.chain.size()).isEqualTo(2);
        assertThat(coordinator.chain.size()).isEqualTo(1);
        assertThat(coordinator.store.status(error.proposalId()).state()).isEqualTo(ProposalState.COMMIT_DECIDED);
        assertCode("OPERACAO_PENDENTE", () -> majority.register(registration("OUTRO")));
        assertCode("CONFLITO_DE_PROPOSTA", () -> coordinator.store.cancel(coordinator.store.proposal(error.proposalId()), false));
        confirmResponseLost.clear();
        assertThat(majority.resolve(error.proposalId()).state()).isEqualTo(ProposalState.CONFIRMED);
        assertThat(coordinator.chain.chain()).isEqualTo(first.chain.chain());
        majority.register(registration("OUTRO"));
    }

    @Test
    void confirmationTimeoutBeforeApplicationDoesNotUndoTheDecision() {
        offline.add(secondUrl); confirmBeforeTimeout.add(firstUrl);
        var error = assertCode("RESULTADO_INCERTO", () -> majority.register(registration("IMV001")));
        assertThat(first.chain.size()).isEqualTo(1);
        assertThat(coordinator.chain.size()).isEqualTo(1);
        assertThat(first.store.status(error.proposalId()).state()).isEqualTo(ProposalState.PREPARED);
        confirmBeforeTimeout.clear();
        majority.resolve(error.proposalId());
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).hasSize(2);
    }

    @Test
    void failureOfOneConfirmationDoesNotUndoAMajorityAlreadyStored() {
        confirmBeforeTimeout.add(secondUrl);
        var result = majority.register(registration("IMV001"));
        assertThat(coordinator.chain.chain()).isEqualTo(first.chain.chain()).hasSize(2);
        assertThat(second.chain.size()).isEqualTo(1);
        confirmBeforeTimeout.clear();
        majority.resolve(result.propostaId());
        assertThat(second.chain.chain()).isEqualTo(coordinator.chain.chain());
    }

    @Test
    void healthCheckOrGenericResponseCannotBeCountedAsStoredVote() {
        when(peers.available(any())).thenReturn(true);
        doReturn(null).when(peers).prepare(any(), any());
        assertCode("SEM_MAIORIA", () -> majority.register(registration("IMV001")));
        assertThat(coordinator.chain.size()).isEqualTo(1);
        verify(peers, never()).available(any());
        verify(peers, never()).confirm(any(), any());
    }

    @Test
    void replicaCannotCreateOrOrderWritesOrConfirmWithoutCoordinatorDecision() {
        var replicaWriter = new MajorityCoordinator(first.settings, first.store, first.properties, peers);
        assertCode("FUNCAO_INCOMPATIVEL", () -> replicaWriter.register(registration("IMV001")));
        var proposal = candidate("IMV001");
        coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.confirm(proposal));
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test
    void restartedReplicaEpochCannotValidateAnOldStorageVote() {
        var proposal = candidate("IMV001");
        coordinator.store.prepare(proposal); first.protocol.prepare(proposal);
        coordinator.store.decideCommit(proposal.proposalId(), List.of(new ProposalStatus.Vote(first.settings.id(), UUID.randomUUID().toString(), firstUrl.toString())));
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.confirm(proposal));
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test
    void restartedCoordinatorCannotAuthorizeAnOldProposal() {
        var proposal = candidate("IMV001");
        coordinator.store.prepare(proposal);
        first.protocol.prepare(proposal);
        doReturn(new ProposalStatus(proposal.proposalId(),
                proposal.coordinatorEpoch(), "COORD", UUID.randomUUID().toString(), proposal.block().index(), proposal.block().hash(),
                ProposalState.CONFIRMED, false, List.of(new ProposalStatus.Vote("REP-1", first.store.epoch(), firstUrl.toString())))).when(peers).proposalStatus(eq(coordinatorUrl), anyString());
        assertCode("CONFLITO_DE_PROPOSTA", () -> first.protocol.confirm(proposal));
    }

    @Test
    void concurrentDuplicateRegistrationsConfirmOnlyOneBlock() throws Exception {
        var results = concurrently(() -> registerOutcome("IMV001"), () -> registerOutcome(" imv001 "));
        assertThat(results).containsExactlyInAnyOrder("OK", "DUPLICATE_PROPERTY");
        assertThat(coordinator.chain.size()).isEqualTo(2);
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
    }

    @Test
    void differentConcurrentRegistrationsHaveDistinctSequentialIndices() throws Exception {
        assertThat(concurrently(() -> registerOutcome("A"), () -> registerOutcome("B"))).containsOnly("OK");
        assertThat(coordinator.chain.chain()).extracting(Block::index).containsExactly(0L, 1L, 2L);
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain()).isEqualTo(second.chain.chain());
    }

    @Test
    void concurrentTransfersPreserveThePreviousOwnerAndCompleteHistory() throws Exception {
        majority.register(registration("IMV001"));
        concurrently(() -> majority.transfer(new TransferPropertyRequest("IMV001", "João")).imovel().proprietario(),
                () -> majority.transfer(new TransferPropertyRequest("IMV001", "Ana")).imovel().proprietario());
        var history = coordinator.properties.history("IMV001");
        assertThat(history).hasSize(3);
        assertThat(history.get(2).proprietarioAnterior()).isEqualTo(history.get(1).proprietarioResultante());
        assertThat(first.properties.history("IMV001")).isEqualTo(history);
        assertThat(coordinator.chain.validate().valid()).isTrue();
    }

    @Test
    void queriesDoNotWaitForTheNetworkWriteMonitor() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) { throw new AssertionError("Teste não liberou a preparação."); }
            return first.protocol.prepare(call.getArgument(1));
        }).when(peers).prepare(eq(firstUrl), any());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var operation = executor.submit(() -> majority.register(registration("IMV001")));
            try {
                assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                assertTimeoutPreemptively(Duration.ofMillis(500), () -> {
                    assertThat(coordinator.properties.list()).isEmpty();
                    assertThat(coordinator.chain.chain()).hasSize(1);
                });
            } finally { release.countDown(); }
            operation.get(5, TimeUnit.SECONDS);
        }
    }

    private Block signed(long index, Block source, String previous) {
        return new Block(index, source.timestamp(), source.data(), previous, coordinator.hashes.generate(index, source.timestamp(), source.data(), previous));
    }
    private ApiException assertCode(String code, Runnable operation) {
        var failure = catchThrowable(operation::run);
        assertThat(failure).isInstanceOf(ApiException.class);
        var error = (ApiException) failure;
        assertThat(error.code()).isEqualTo(code);
        return error;
    }
    private String registerOutcome(String id) {
        try { majority.register(registration(id)); return "OK"; }
        catch (PropertyDomainException invalid) { return invalid.code().name(); }
    }
    private List<String> concurrently(Callable<String> first, Callable<String> second) throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var a = executor.submit(() -> { start.await(); return first.call(); });
            var b = executor.submit(() -> { start.await(); return second.call(); });
            start.countDown();
            return List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
        }
    }
}
