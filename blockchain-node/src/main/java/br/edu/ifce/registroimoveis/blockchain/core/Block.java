package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/** Campos de referência ausentes são preservados para a validação de blocos externos. */
public record Block(@JsonProperty(value = "index", required = true) @JsonSetter(nulls = Nulls.FAIL) long index,
                    Instant timestamp, JsonNode data, String previousHash, String hash) {
    public Block {
        data = data == null ? null : JsonData.snapshot(data);
    }

    @Override
    public JsonNode data() {
        return data == null ? null : data.deepCopy();
    }
}
