package br.edu.ifce.registroimoveis.blockchain;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BlockchainNodeApplication {
    public static void main(String[] args) {
        SpringApplication.run(BlockchainNodeApplication.class, args);
    }
}
