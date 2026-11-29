package br.edu.ifce.registroimoveis.blockchain.property;

public record RegisterPropertyRequest(String imovelId, String endereco, String proprietario) {
}
