package br.edu.ifce.registroimoveis.web.blockchain;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "COORDINATOR_URL=http://127.0.0.1:1", "REPLICA_URLS=http://127.0.0.1:2,http://127.0.0.1:3",
        "HTTP_CONNECT_TIMEOUT=100ms", "HTTP_READ_TIMEOUT=100ms"
})
class WebHealthIndependenceTests {
    @Autowired TestRestTemplate http;

    @Test
    void webRemainsHealthyAndMonitoringAccessibleWithAllPeersUnreachable() {
        var health = http.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode().value()).isEqualTo(200);
        assertThat(health.getBody()).contains("\"status\":\"UP\"");
        var nodes = http.getForEntity("/api/nodes", BlockchainGateway.NodeStatus[].class);
        assertThat(nodes.getStatusCode().value()).isEqualTo(200);
        assertThat(nodes.getBody()).hasSize(3).allMatch(node -> !node.disponivel());
        assertThat(http.getForEntity("/api/properties", ApiError.class).getStatusCode().value()).isEqualTo(503);
        assertThat(http.getForEntity("/", String.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.getForEntity("/api/server-info", String.class).getStatusCode().value()).isEqualTo(200);
    }
}
