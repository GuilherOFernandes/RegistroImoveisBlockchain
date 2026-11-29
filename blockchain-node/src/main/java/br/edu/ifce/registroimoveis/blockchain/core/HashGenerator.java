package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

@Component
public class HashGenerator {
    private static final JsonFactory JSON = new JsonFactory();

    /** SHA-256 do JSON UTF-8 compacto, sem o campo hash; não é uma implementação do RFC 8785. */
    public String generate(long index, Instant timestamp, JsonNode data, String previousHash) {
        if (index < 0 || timestamp == null || data == null || data.isNull() || previousHash == null) {
            throw new IllegalArgumentException("Índice, timestamp, dados e hash anterior devem ser válidos.");
        }
        var snapshot = JsonData.snapshot(data);
        try {
            var output = new ByteArrayOutputStream();
            // O gerador escreve UTF-8 e delimita os campos, evitando concatenações ambíguas.
            try (var json = JSON.createGenerator(output)) {
                json.writeStartObject();
                json.writeNumberField("index", index);
                json.writeStringField("timestamp", timestamp.toString());
                json.writeFieldName("data");
                JsonData.write(json, snapshot);
                json.writeStringField("previousHash", previousHash);
                json.writeEndObject();
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(output.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Não foi possível calcular o hash do bloco.", exception);
        }
    }
}
