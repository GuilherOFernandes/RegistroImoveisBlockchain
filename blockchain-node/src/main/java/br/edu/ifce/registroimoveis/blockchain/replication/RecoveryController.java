package br.edu.ifce.registroimoveis.blockchain.replication;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RecoveryController {
    private final ProposalStore store;
    public RecoveryController(ProposalStore store) { this.store = store; }
    @GetMapping("/internal/recovery") public RecoverySnapshot snapshot() { return store.recoverySnapshot(); }
}
