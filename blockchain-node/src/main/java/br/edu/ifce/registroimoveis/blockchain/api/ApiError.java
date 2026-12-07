package br.edu.ifce.registroimoveis.blockchain.api;

public record ApiError(String codigo, String mensagem, String propostaId, br.edu.ifce.registroimoveis.blockchain.core.ValidationResult validacao) {
    public ApiError(String codigo, String mensagem, String propostaId) { this(codigo, mensagem, propostaId, null); }
    public ApiError(String codigo, String mensagem) { this(codigo, mensagem, null); }
}
