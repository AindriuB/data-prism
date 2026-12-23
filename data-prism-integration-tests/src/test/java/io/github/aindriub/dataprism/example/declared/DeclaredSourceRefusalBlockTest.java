package io.github.aindriub.dataprism.example.declared;

import io.github.aindriub.dataprism.example.declared.constructor.ConstructorApplication;
import io.github.aindriub.dataprism.example.declared.mediatype.MediaTypeApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * What a developer who uses the starter reads when the startup probe refuses a declared source. Each app has a
 * package of its own, since the scan takes the application's package and two sources of one name clash.
 */
class DeclaredSourceRefusalBlockTest {

    @Test
    @DisplayName("a refusing record constructor is named in the block")
    void namesTheConstructor() {
        assertThat(refusedStart(ConstructorApplication.class).lines())
                .contains("Where: loans @RequestBody constructor");
    }

    @Test
    @DisplayName("an accept that is not a media type is named by its exception in the block")
    void namesTheProbeFailure() {
        assertThat(refusedStart(MediaTypeApplication.class).lines())
                .contains("Where: loans startup probe (InvalidMediaTypeException)");
    }

    /** Starts the application, which must refuse, and returns all it printed, none of it the planted media type. */
    private static String refusedStart(Class<?> application) {
        PrintStream out = System.out;
        PrintStream err = System.err;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream captured = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        Throwable failure;
        System.setOut(captured);
        System.setErr(captured);
        try {
            failure = catchThrowable(() -> new SpringApplicationBuilder(application)
                    .web(WebApplicationType.SERVLET)
                    .run("--spring.config.location=classpath:/embedded/application.yaml",
                            "--dataprism.sources.loans.base-url=https://loans.example.invalid",
                            "--dataprism.sources.loans.timeout=2s")
                    .close());
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        String printed = bytes.toString(StandardCharsets.UTF_8);
        assertThat(failure).isNotNull();
        assertThat(printed).contains("INVALID_DECLARED_SOURCE").doesNotContain("PLANTED");
        return printed;
    }
}
