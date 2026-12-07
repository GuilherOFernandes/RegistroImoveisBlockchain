package br.edu.ifce.registroimoveis.blockchain.storage;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component
public class StorageHealth implements HealthIndicator {
    private final NodeStorage storage;
    public StorageHealth(NodeStorage storage) { this.storage = storage; }
    @Override public Health health() { return storage.valid() ? Health.up().build() : Health.down().withDetail("storage", "INTEGRIDADE_COMPROMETIDA").build(); }
}
