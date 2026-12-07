package br.edu.ifce.registroimoveis.blockchain.property;

public class PropertyDomainException extends RuntimeException {
    public enum Code {
        INVALID_INPUT, DUPLICATE_PROPERTY, PROPERTY_NOT_FOUND, SAME_OWNER,
        OPERATION_CONFLICT, STRUCTURAL_INTEGRITY, SEMANTIC_INCONSISTENCY
    }

    private final Code code;
    private final Integer blockIndex;

    public PropertyDomainException(Code code, String message) {
        this(code, message, null);
    }
    public PropertyDomainException(Code code, String message, Integer blockIndex) {
        super(message);
        this.code = code;
        this.blockIndex = blockIndex;
    }

    public Code code() {
        return code;
    }
    public Integer blockIndex() { return blockIndex; }
}
