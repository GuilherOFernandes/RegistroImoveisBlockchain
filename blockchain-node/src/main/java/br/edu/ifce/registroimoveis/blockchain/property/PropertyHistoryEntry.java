package br.edu.ifce.registroimoveis.blockchain.property;

import java.time.Instant;

public record PropertyHistoryEntry(String imovelId, OperationType operacao, String proprietarioAnterior,
                                   String proprietarioResultante, Instant dataHora, long indiceBloco, String hashBloco) {
}
