package br.edu.ifce.registroimoveis.web.blockchain;

public record ApiError(String codigo, String mensagem, String propostaId, com.fasterxml.jackson.databind.JsonNode validacao) {
    public ApiError(String codigo, String mensagem, String propostaId) { this(codigo, mensagem, propostaId, null); }
    public ApiError(String codigo, String mensagem) { this(codigo, mensagem, null); }
}
