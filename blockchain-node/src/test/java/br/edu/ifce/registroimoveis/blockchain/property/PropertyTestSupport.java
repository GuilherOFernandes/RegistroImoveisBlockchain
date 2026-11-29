package br.edu.ifce.registroimoveis.blockchain.property;

import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import br.edu.ifce.registroimoveis.blockchain.core.BlockchainValidator;
import br.edu.ifce.registroimoveis.blockchain.core.GenesisBlockFactory;
import br.edu.ifce.registroimoveis.blockchain.core.HashGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class PropertyTestSupport {
    final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final HashGenerator hashes = new HashGenerator();
    final GenesisBlockFactory genesis = new GenesisBlockFactory(hashes);
    final BlockchainValidator validator = new BlockchainValidator(hashes, genesis);
    final BlockchainService blockchain = new BlockchainService(hashes, genesis, validator);
    final PropertyStateReconstructor reconstructor = new PropertyStateReconstructor(validator);
    final PropertyService service = new PropertyService(blockchain, reconstructor);

    RegisterPropertyRequest registration(String id, String owner) {
        return new RegisterPropertyRequest(id, "Rua A, 100", owner);
    }

    JsonNode json(String text) {
        try {
            return mapper.readTree(text);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    void assertRejected(PropertyDomainException.Code code, Runnable operation) {
        var before = blockchain.chain();
        var exception = catchThrowable(operation::run);
        assertThat(exception).isInstanceOf(PropertyDomainException.class);
        assertThat(((PropertyDomainException) exception).code()).isEqualTo(code);
        assertThat(exception.getMessage()).isNotBlank();
        assertThat(blockchain.chain()).isEqualTo(before);
    }
}
