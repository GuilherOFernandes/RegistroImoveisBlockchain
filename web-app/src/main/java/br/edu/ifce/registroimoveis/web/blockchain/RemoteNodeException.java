package br.edu.ifce.registroimoveis.web.blockchain;

public class RemoteNodeException extends RuntimeException {
    private final int status;
    private final String code;
    private final String proposalId;

    public RemoteNodeException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public RemoteNodeException(int status, String code, String message, String proposalId) {
        super(message);
        this.status = status;
        this.code = code;
        this.proposalId = proposalId;
    }

    public int status() { return status; }
    public String code() { return code; }
    public String proposalId() { return proposalId; }
}
