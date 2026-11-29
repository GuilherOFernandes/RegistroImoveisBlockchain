package br.edu.ifce.registroimoveis.blockchain.core;

/** blockIndex é a posição do bloco na lista analisada; null indica um erro da cadeia inteira. */
public record ValidationResult(boolean valid, Integer blockIndex, String message) {
    public static ValidationResult success() {
        return new ValidationResult(true, null, "Blockchain válida.");
    }

    public static ValidationResult failure(Integer blockIndex, String message) {
        return new ValidationResult(false, blockIndex, message);
    }
}
