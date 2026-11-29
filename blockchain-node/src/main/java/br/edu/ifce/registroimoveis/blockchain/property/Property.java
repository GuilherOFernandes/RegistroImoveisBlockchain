package br.edu.ifce.registroimoveis.blockchain.property;

import java.time.Instant;

public record Property(String imovelId, String endereco, String proprietario, Instant dataCadastro) {
}
