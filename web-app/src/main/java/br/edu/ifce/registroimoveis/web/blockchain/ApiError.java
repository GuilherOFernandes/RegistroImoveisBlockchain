package br.edu.ifce.registroimoveis.web.blockchain;

public record ApiError(String codigo, String mensagem, String propostaId) {
    public ApiError(String codigo, String mensagem) { this(codigo, mensagem, null); }
}
