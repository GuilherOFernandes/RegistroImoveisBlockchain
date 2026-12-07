package br.edu.ifce.registroimoveis.web.blockchain;

public class RemoteNodeException extends RuntimeException {
    private final int status;
    private final String code;
    private final String proposalId;
    private final com.fasterxml.jackson.databind.JsonNode validation;

    public RemoteNodeException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public RemoteNodeException(int status, String code, String message, String proposalId) {
        this(status, code, message, proposalId, null);
    }
    public RemoteNodeException(int status, String code, String message, String proposalId, com.fasterxml.jackson.databind.JsonNode validation) {
        super(message);
        this.status = status;
        this.code = code;
        this.proposalId = proposalId;
        this.validation = validation == null ? null : validation.deepCopy();
    }

    public int status() { return status; }
    public String code() { return code; }
    public String proposalId() { return proposalId; }
    public com.fasterxml.jackson.databind.JsonNode validation() { return validation == null ? null : validation.deepCopy(); }
}
