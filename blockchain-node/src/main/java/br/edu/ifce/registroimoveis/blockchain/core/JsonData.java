package br.edu.ifce.registroimoveis.blockchain.core;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.util.TreeMap;

/** Representação JSON própria: objetos ordenados, arrays em ordem e números decimais normalizados. */
final class JsonData {
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private JsonData() {
    }

    static JsonNode snapshot(JsonNode value) {
        if (value.isObject()) {
            var fields = new TreeMap<String, JsonNode>();
            value.properties().forEach(entry -> fields.put(entry.getKey(), snapshot(entry.getValue())));
            return NODES.objectNode().setAll(fields);
        }
        if (value.isArray()) {
            var array = NODES.arrayNode();
            value.forEach(element -> array.add(snapshot(element)));
            return array;
        }
        if (value.isNull()) {
            return NODES.nullNode();
        }
        if (value.isTextual()) {
            return NODES.textNode(value.textValue());
        }
        if (value.isBoolean()) {
            return NODES.booleanNode(value.booleanValue());
        }
        if (value.isNumber()) {
            var type = value.numberType();
            if ((type == com.fasterxml.jackson.core.JsonParser.NumberType.FLOAT
                    || type == com.fasterxml.jackson.core.JsonParser.NumberType.DOUBLE)
                    && !Double.isFinite(value.doubleValue())) {
                throw new IllegalArgumentException("Os dados não podem conter números não finitos.");
            }
            return NODES.numberNode(value.decimalValue().stripTrailingZeros());
        }
        throw new IllegalArgumentException("Os dados devem conter somente valores JSON válidos.");
    }

    static void write(JsonGenerator json, JsonNode value) throws IOException {
        if (value.isObject()) {
            json.writeStartObject();
            for (var field : value.properties()) {
                json.writeFieldName(field.getKey());
                write(json, field.getValue());
            }
            json.writeEndObject();
        } else if (value.isArray()) {
            json.writeStartArray();
            for (var element : value) {
                write(json, element);
            }
            json.writeEndArray();
        } else if (value.isNumber()) {
            json.writeNumber(value.decimalValue().toPlainString());
        } else if (value.isTextual()) {
            json.writeString(value.textValue());
        } else if (value.isBoolean()) {
            json.writeBoolean(value.booleanValue());
        } else {
            json.writeNull();
        }
    }
}
