package br.edu.ifce.registroimoveis.web.blockchain;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blockchain")
public record BlockchainProperties(URI coordinatorUrl, List<URI> replicaUrls, String coordinatorId,
                                   List<String> replicaIds, Duration connectTimeout, Duration readTimeout, Duration writeTimeout) {
    public BlockchainProperties(URI coordinatorUrl, List<URI> replicaUrls, String coordinatorId,
                                List<String> replicaIds, Duration connectTimeout, Duration readTimeout) {
        this(coordinatorUrl, replicaUrls, coordinatorId, replicaIds, connectTimeout, readTimeout, readTimeout);
    }
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public BlockchainProperties {
        replicaUrls = List.copyOf(replicaUrls);
        replicaIds = List.copyOf(replicaIds);
        if (coordinatorUrl == null || coordinatorId == null || replicaUrls.size() != 2 || replicaIds.size() != 2
                || connectTimeout == null || readTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()
                || readTimeout.isZero() || readTimeout.isNegative() || writeTimeout == null || writeTimeout.isZero() || writeTimeout.isNegative()) {
            throw new IllegalArgumentException("Configure um coordenador, duas réplicas e limites de tempo positivos.");
        }
    }

    public List<Target> targets() {
        return List.of(new Target(coordinatorUrl, coordinatorId, "COORDENADOR"),
                new Target(replicaUrls.get(0), replicaIds.get(0), "REPLICA"),
                new Target(replicaUrls.get(1), replicaIds.get(1), "REPLICA"));
    }

    public record Target(URI url, String nodeId, String role) {
    }
}
