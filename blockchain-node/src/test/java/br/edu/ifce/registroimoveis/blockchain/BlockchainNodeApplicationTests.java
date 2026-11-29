package br.edu.ifce.registroimoveis.blockchain;

import br.edu.ifce.registroimoveis.blockchain.core.BlockchainService;
import java.net.URI;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "NODE_ID=BLOCKCHAIN-TESTE", "NODE_ROLE=COORDENADOR",
        "COORDINATOR_URL=http://coordenador-teste:8080",
        "REPLICA_URLS=http://replica-a:8080,http://replica-b:8080",
        "STORAGE_DIRECTORY=./target/dados-teste"
})
class BlockchainNodeApplicationTests {
    @Autowired
    private TestRestTemplate http;

    @Autowired
    private NodeProperties node;

    @Autowired
    private BlockchainService blockchain;

    @Test
    void blockchainStartsWithAValidGenesisBlock() {
        assertThat(blockchain.size()).isEqualTo(1);
        assertThat(blockchain.lastBlock().index()).isZero();
        assertThat(blockchain.validate().valid()).isTrue();
    }

    @Test
    void contextLoadsWithConfiguredNode() {
        assertThat(node.id()).isEqualTo("BLOCKCHAIN-TESTE");
        assertThat(node.role()).isEqualTo(NodeProperties.Role.COORDENADOR);
        assertThat(node.coordinatorUrl()).isEqualTo(URI.create("http://coordenador-teste:8080"));
        assertThat(node.replicaUrls()).containsExactly(URI.create("http://replica-a:8080"), URI.create("http://replica-b:8080"));
        assertThat(node.storageDirectory().normalize()).isEqualTo(Path.of("./target/dados-teste").normalize());
    }

    @Test
    void nodeInfoIdentifiesNodeAndRole() {
        var response = http.getForEntity("/api/node-info", NodeInfoController.NodeInfo.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(new NodeInfoController.NodeInfo("BLOCKCHAIN-TESTE", NodeProperties.Role.COORDENADOR));
    }

    @Test
    void healthReportsAvailableWithoutPeers() {
        var response = http.getForEntity("/actuator/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }
}
