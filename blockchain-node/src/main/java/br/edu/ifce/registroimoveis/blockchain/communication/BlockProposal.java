package br.edu.ifce.registroimoveis.blockchain.communication;

import br.edu.ifce.registroimoveis.blockchain.core.Block;

/** O hash identifica a proposta; a época identifica o processo coordenador que a criou. */
public record BlockProposal(String proposalId, String coordinatorEpoch, Block block) {
    public BlockProposal(Block block) {
        this(block.hash(), "contrato-sem-coordenador", block);
    }
}
