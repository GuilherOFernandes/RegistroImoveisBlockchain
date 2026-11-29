package br.edu.ifce.registroimoveis.blockchain.communication;

import br.edu.ifce.registroimoveis.blockchain.core.Block;

/** Contrato de transporte futuro; não há envio, inclusão ou confirmação associado a este modelo. */
public record BlockProposal(Block block) {
}
