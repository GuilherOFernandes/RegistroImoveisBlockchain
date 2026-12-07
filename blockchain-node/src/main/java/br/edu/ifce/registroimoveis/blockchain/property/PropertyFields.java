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
        var normalized = required(value, "O identificador do imóvel");
        if (!normalized.matches("[A-Za-z0-9_-]+")) {
            throw new PropertyDomainException(PropertyDomainException.Code.INVALID_INPUT,
                    "O identificador deve conter somente letras ASCII, números, hífen ou underscore.");
        }
        return comparisonKey(normalized);
    }

    static boolean sameOwner(String first, String second) {
        return comparisonKey(first).equals(comparisonKey(second));
    }

    private static String comparisonKey(String value) {
        return Normalizer.normalize(value.toUpperCase(Locale.ROOT), Normalizer.Form.NFC);
    }
}
