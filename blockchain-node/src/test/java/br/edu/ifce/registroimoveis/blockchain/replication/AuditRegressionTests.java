package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuditRegressionTests extends ClusterFixture {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unexpectedPrepareFailureIsCancelledAndCanBeResolvedWithoutChangingTheChain(boolean stored) {
        var failure = new IllegalStateException("Falha inesperada simulada");
        doAnswer(call -> {
            if (stored) { first.protocol.prepare(call.getArgument(1)); }
            throw failure;
        }).when(peers).prepare(eq(firstUrl), any());
        doThrow(uncertain()).when(peers).cancel(eq(firstUrl), any());
        var error = error(() -> majority.register(registration("IMV001")));
        assertThat(error.code()).isEqualTo("ERRO_INTERNO");
        assertThat(error.getCause()).isSameAs(failure);
        assertThat(error.proposalId()).isNotBlank();
        var status = coordinator.store.status(error.proposalId());
        assertThat(status.state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(status.resolutionRequired()).isTrue();
        assertThat(coordinator.chain.size()).isEqualTo(1);
        assertThat(first.chain.size()).isEqualTo(1);
        assertThat(error(() -> majority.register(registration("OUTRO"))).code()).isEqualTo("OPERACAO_PENDENTE");
        verify(peers, never()).prepare(eq(secondUrl), any());
        verify(peers, times(1)).cancel(eq(firstUrl), any());
        doAnswer(call -> first.protocol.cancel(call.getArgument(1))).when(peers).cancel(eq(firstUrl), any());
        assertThat(majority.resolve(error.proposalId()).resolutionRequired()).isFalse();
        doAnswer(call -> first.protocol.prepare(call.getArgument(1))).when(peers).prepare(eq(firstUrl), any());
        majority.register(registration("OUTRO"));
        assertThat(coordinator.chain.size()).isEqualTo(2);
        assertThat(first.chain.chain()).isEqualTo(coordinator.chain.chain());
    }

    @Test
    void unexpectedFailureOnSecondReplicaAlsoCleansThePreviouslyStoredFirstVote() {
        doThrow(new IllegalStateException("Falha inesperada")).when(peers).prepare(eq(secondUrl), any());
        var error = error(() -> majority.register(registration("IMV001")));
        assertThat(coordinator.store.status(error.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(coordinator.store.status(error.proposalId()).resolutionRequired()).isFalse();
        assertThat(first.store.status(error.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        verify(peers).cancel(eq(firstUrl), any());
        verify(peers).cancel(eq(secondUrl), any());
        assertThat(coordinator.chain.size()).isEqualTo(1);
        assertThat(first.chain.size()).isEqualTo(1);
    }

    @Test
    void interruptedPreparedOperationCanBeResolvedUnderTheWriteMonitor() {
        var proposal = candidate("IMV001");
        coordinator.store.prepare(proposal);
        first.protocol.prepare(proposal);
        assertThat(majority.resolve(proposal.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(first.store.status(proposal.proposalId()).state()).isEqualTo(ProposalState.CANCELLED);
        assertThat(coordinator.chain.size()).isEqualTo(1);
        majority.register(registration("OUTRO"));
    }

    @Test
    void unexpectedConfirmationFailureNeverCancelsTheCommitDecision() {
        doThrow(new IllegalStateException("Falha de confirmação")).when(peers).confirm(eq(firstUrl), any());
        var error = error(() -> majority.register(registration("IMV001")));
        assertThat(error.code()).isEqualTo("RESULTADO_INCERTO");
        assertThat(coordinator.store.status(error.proposalId()).state()).isEqualTo(ProposalState.COMMIT_DECIDED);
        verify(peers, never()).cancel(any(), any());
        assertThat(error(() -> majority.register(registration("OUTRO"))).code()).isEqualTo("OPERACAO_PENDENTE");
        doAnswer(call -> first.protocol.confirm(call.getArgument(1))).when(peers).confirm(eq(firstUrl), any());
        assertThat(majority.resolve(error.proposalId()).state()).isEqualTo(ProposalState.CONFIRMED);
    }

    @Test
    void unexpectedCancellationFailureKeepsTargetsForResolution() {
        prepareBeforeTimeout.add(firstUrl); statusUnavailable.add(firstUrl); offline.add(secondUrl);
        doThrow(new IllegalStateException("Falha na limpeza")).when(peers).cancel(eq(firstUrl), any());
        var error = error(() -> majority.register(registration("IMV001")));
        assertThat(error.code()).isEqualTo("ERRO_INTERNO");
        assertThat(coordinator.store.status(error.proposalId()).resolutionRequired()).isTrue();
        doAnswer(call -> first.protocol.cancel(call.getArgument(1))).when(peers).cancel(eq(firstUrl), any());
        assertThat(majority.resolve(error.proposalId()).resolutionRequired()).isFalse();
    }

    @Test
    void cancellationTargetsAreUniqueOrderedAndRetriedOncePerRound() {
        doThrow(uncertain()).when(peers).prepare(any(), any());
        doThrow(uncertain()).when(peers).proposalStatus(any(), anyString());
        doThrow(uncertain()).when(peers).cancel(any(), any());
        var error = error(() -> majority.register(registration("IMV001")));
        var order = inOrder(peers);
        order.verify(peers).cancel(eq(firstUrl), any());
        order.verify(peers).cancel(eq(secondUrl), any());
        verify(peers, times(1)).cancel(eq(firstUrl), any());
        verify(peers, times(1)).cancel(eq(secondUrl), any());
        assertThat(majority.resolve(error.proposalId()).resolutionRequired()).isTrue();
        verify(peers, times(2)).cancel(eq(firstUrl), any());
        verify(peers, times(2)).cancel(eq(secondUrl), any());
    }

    @Test
    void unknownProposalDoesNotReserveReplicaAndValidProposalStillWorks() {
        var unknown = candidate("UNKNOWN");
        assertThat(error(() -> first.protocol.prepare(unknown)).code()).isEqualTo("CONFLITO_DE_PROPOSTA");
        assertThat(error(() -> first.store.status(unknown.proposalId())).status()).isEqualTo(404);
        majority.register(registration("VALID"));
        assertThat(first.chain.size()).isEqualTo(2);
    }

    @Test
    void mismatchedEpochDoesNotReserveReplica() {
        var original = candidate("IMV001");
        coordinator.store.prepare(original);
        var changed = new BlockProposal(original.proposalId(), UUID.randomUUID().toString(), original.block());
        assertThat(error(() -> first.protocol.prepare(changed)).code()).isEqualTo("CONFLITO_DE_PROPOSTA");
        assertThat(first.protocol.prepare(original).state()).isEqualTo(ProposalState.PREPARED);
    }

    @Test
    void unavailableCoordinatorDoesNotReserveReplicaButKnownMessagesRemainIdempotent() {
        var proposal = candidate("IMV001"); coordinator.store.prepare(proposal);
        offline.add(coordinatorUrl);
        assertThat(error(() -> first.protocol.prepare(proposal)).status()).isEqualTo(503);
        assertThat(error(() -> first.store.status(proposal.proposalId())).status()).isEqualTo(404);
        offline.clear(); first.protocol.prepare(proposal); offline.add(coordinatorUrl);
        assertThat(first.protocol.prepare(proposal).state()).isEqualTo(ProposalState.PREPARED);
    }

    @Test
    void cancelledCoordinatorProposalCannotOccupyReplica() {
        var proposal = candidate("IMV001"); coordinator.store.prepare(proposal); coordinator.store.cancel(proposal, false);
        assertThat(error(() -> first.protocol.prepare(proposal)).code()).isEqualTo("CONFLITO_DE_PROPOSTA");
        assertThat(error(() -> first.store.status(proposal.proposalId())).status()).isEqualTo(404);
        majority.register(registration("VALID"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"node", "epoch", "id", "index", "hash"})
    void coordinatorReceiptMustMatchEveryIdentityField(String field) {
        var proposal = candidate("IMV001"); coordinator.store.prepare(proposal);
        var valid = coordinator.store.status(proposal.proposalId());
        var invalid = new ProposalStatus(field.equals("id") ? "f".repeat(64) : valid.proposalId(), valid.coordinatorEpoch(),
                field.equals("node") ? "OTHER" : valid.nodeId(), field.equals("epoch") ? UUID.randomUUID().toString() : valid.nodeEpoch(),
                field.equals("index") ? 2 : valid.index(), field.equals("hash") ? "f".repeat(64) : valid.hash(),
                valid.state(), false, List.of());
        doReturn(invalid).when(peers).proposalStatus(eq(coordinatorUrl), anyString());
        assertThat(error(() -> first.protocol.prepare(proposal)).code()).isEqualTo("CONFLITO_DE_PROPOSTA");
        assertThat(error(() -> first.store.status(proposal.proposalId())).status()).isEqualTo(404);
    }

    @Test
    void cancellationArrivingDuringCoordinatorLookupPreventsLatePreparation() {
        var proposal = candidate("IMV001"); coordinator.store.prepare(proposal);
        var old = coordinator.store.status(proposal.proposalId());
        doAnswer(call -> {
            coordinator.store.cancel(proposal, false); first.store.cancel(proposal, false); return old;
        }).when(peers).proposalStatus(eq(coordinatorUrl), eq(proposal.proposalId()));
        assertThat(error(() -> first.protocol.prepare(proposal)).code()).isEqualTo("CONFLITO_DE_PROPOSTA");
        assertThat(first.chain.size()).isEqualTo(1);
    }

    private ApiException error(Runnable action) {
        var failure = catchThrowable(action::run);
        assertThat(failure).isInstanceOf(ApiException.class);
        return (ApiException) failure;
    }
}
