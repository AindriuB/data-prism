package io.github.aindriub.dataprism.example.starterhttp;

import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.nio.charset.StandardCharsets;

@SpringBootApplication
public class HttpInterfaceExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(HttpInterfaceExampleApplication.class, args);
    }

    /** The starter ships no key resolver: you decide where keys live. This one reads an environment variable. */
    @Bean
    HmacKeyReferenceResolver hmacKeys() {
        return (keyId, variable) -> {
            String key = System.getenv(variable);
            return key == null ? null : key.getBytes(StandardCharsets.UTF_8);
        };
    }
}
