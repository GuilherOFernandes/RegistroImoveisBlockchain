package br.edu.ifce.registroimoveis.blockchain.property;

import java.text.Normalizer;
import java.util.Locale;

final class PropertyFields {
    private PropertyFields() {
    }

    static String required(String value, String field) {
        if (value == null) {
            throw new PropertyDomainException(PropertyDomainException.Code.INVALID_INPUT, field + " é obrigatório.");
        }
        var normalized = Normalizer.normalize(value, Normalizer.Form.NFC)
                .replaceAll("[\\p{javaWhitespace}\\p{Zs}]+", " ").strip();
        if (normalized.isEmpty()) {
            throw new PropertyDomainException(PropertyDomainException.Code.INVALID_INPUT, field + " não pode estar vazio.");
        }
        return normalized;
    }

    static String identifier(String value) {
        return comparisonKey(required(value, "O identificador do imóvel"));
    }

    static boolean sameOwner(String first, String second) {
        return comparisonKey(first).equals(comparisonKey(second));
    }

    private static String comparisonKey(String value) {
        return Normalizer.normalize(value.toUpperCase(Locale.ROOT), Normalizer.Form.NFC);
    }
}
