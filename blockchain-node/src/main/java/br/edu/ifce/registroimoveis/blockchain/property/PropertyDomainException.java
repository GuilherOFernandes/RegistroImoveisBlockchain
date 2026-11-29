package br.edu.ifce.registroimoveis.blockchain.property;

public class PropertyDomainException extends RuntimeException {
    public enum Code {
        INVALID_INPUT, DUPLICATE_PROPERTY, PROPERTY_NOT_FOUND, SAME_OWNER,
        OPERATION_CONFLICT, STRUCTURAL_INTEGRITY, SEMANTIC_INCONSISTENCY
    }

    private final Code code;

    public PropertyDomainException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
