package br.edu.ifce.registroimoveis.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.instance")
public record InstanceProperties(String id) {
}
