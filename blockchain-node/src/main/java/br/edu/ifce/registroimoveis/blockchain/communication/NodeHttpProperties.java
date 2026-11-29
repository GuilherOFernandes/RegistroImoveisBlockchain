package br.edu.ifce.registroimoveis.blockchain.communication;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "blockchain.http")
public record NodeHttpProperties(Duration connectTimeout, Duration readTimeout) {
    public NodeHttpProperties {
        if (connectTimeout == null || readTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()
                || readTimeout.isNegative() || readTimeout.isZero()) {
            throw new IllegalArgumentException("Os limites de conexão e leitura devem ser positivos.");
        }
    }
}
