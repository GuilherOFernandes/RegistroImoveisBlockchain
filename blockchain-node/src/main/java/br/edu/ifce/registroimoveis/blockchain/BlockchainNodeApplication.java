package br.edu.ifce.registroimoveis.blockchain;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@org.springframework.scheduling.annotation.EnableScheduling
public class BlockchainNodeApplication {
    public static void main(String[] args) {
        java.security.Security.setProperty("networkaddress.cache.ttl", "1");
        java.security.Security.setProperty("networkaddress.cache.negative.ttl", "0");
        System.setProperty("jdk.httpclient.keepalive.timeout", "1");
        SpringApplication.run(BlockchainNodeApplication.class, args);
    }
}
