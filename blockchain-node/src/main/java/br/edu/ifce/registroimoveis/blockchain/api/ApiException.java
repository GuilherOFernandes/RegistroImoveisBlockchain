package br.edu.ifce.registroimoveis.blockchain.api;

public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    private final String proposalId;

    public ApiException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public ApiException(int status, String code, String message, String proposalId) {
        this(status, code, message, proposalId, null);
    }

    public ApiException(int status, String code, String message, String proposalId, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.proposalId = proposalId;
    }

    public int status() { return status; }
    public String code() { return code; }
    public String proposalId() { return proposalId; }
}
