package br.edu.ifce.registroimoveis.blockchain;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blockchain.node")
public record NodeProperties(String id, Role role, URI coordinatorUrl,
                             List<URI> replicaUrls, Path storageDirectory, String coordinatorId) {
    public NodeProperties {
        if (coordinatorId == null || coordinatorId.isBlank()) { coordinatorId = "BLOCKCHAIN-01"; }
    }

    public enum Role {
        COORDENADOR, REPLICA
    }
}
