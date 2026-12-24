package io.github.aindriub.dataprism.example.starterrecord;

import io.github.aindriub.dataprism.spring.boot.HmacKeyReferenceResolver;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.nio.charset.StandardCharsets;

@SpringBootApplication
public class RecordExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(RecordExampleApplication.class, args);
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
