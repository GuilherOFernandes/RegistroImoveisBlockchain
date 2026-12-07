package br.edu.ifce.registroimoveis.blockchain.replication;

import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.communication.BlockProposal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/proposals")
public class ReplicationController {
    private final ReplicaProtocol replica;
    private final ProposalStore store;
    private final MajorityCoordinator coordinator;

    public ReplicationController(ReplicaProtocol replica, ProposalStore store, MajorityCoordinator coordinator) {
        this.replica = replica; this.store = store; this.coordinator = coordinator;
    }

    @PostMapping
    public ProposalStatus prepare(@RequestBody BlockProposal proposal) { return replica.prepare(proposal); }
    @GetMapping("/{id}")
    public ProposalStatus status(@PathVariable String id) { return store.status(id); }
    @PostMapping("/{id}/confirm")
    public ProposalStatus confirm(@PathVariable String id, @RequestBody BlockProposal proposal) { checkId(id, proposal); return replica.confirm(proposal); }
    @PostMapping("/{id}/cancel")
    public ProposalStatus cancel(@PathVariable String id, @RequestBody BlockProposal proposal) { checkId(id, proposal); return replica.cancel(proposal); }
    @PostMapping("/{id}/resolve")
    public ProposalStatus resolve(@PathVariable String id) { return coordinator.resolve(id); }

    private void checkId(String id, BlockProposal proposal) {
        if (proposal == null || !id.equals(proposal.proposalId())) { throw new ApiException(400, "PROPOSTA_INVALIDA", "A identificação do caminho não corresponde à proposta."); }
    }
}
