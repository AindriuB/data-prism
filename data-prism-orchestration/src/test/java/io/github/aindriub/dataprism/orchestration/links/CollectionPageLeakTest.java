package io.github.aindriub.dataprism.orchestration.links;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.core.link.CollectionPagePayload;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkOpenResult;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Rig;
import io.github.aindriub.dataprism.orchestration.ContextResponse;
import io.github.aindriub.dataprism.orchestration.truncation.TruncationMarker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.MAPPER;
import static io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.delivery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** A truncated or paged run puts no key, record value or page token anywhere but in its {@code next}. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CollectionPageLeakTest {

    /** The subject id, the record ids, the chainable keys and the raw names of the fixture. */
    private static final List<String> RAW = List.of("subject-secret-1", "PARCEL-KEY-1", "DEPOT-KEY-10",
            "Secretname");

    private Logger root;
    private Level before;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void captureEverything() {
        root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        before = root.getLevel();
        root.setLevel(Level.TRACE);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
        root.setLevel(before);
    }

    private String logs() {
        StringBuilder out = new StringBuilder();
        for (ILoggingEvent event : appender.list) {
            out.append(event.getFormattedMessage()).append(' ').append(event.getMDCPropertyMap()).append('\n');
            if (event.getThrowableProxy() != null) {
                out.append(ThrowableProxyUtil.asString(event.getThrowableProxy()));
            }
        }
        return out.toString();
    }

    private static void assertClean(String where, String text, List<String> secrets) {
        for (String secret : secrets) {
            if (text.contains(secret)) {
                write(where, text);
            }
            assertThat(text).as(where).doesNotContain(secret);
        }
    }

    private static void write(String where, String text) {
        try {
            Path logs = Files.createDirectories(Path.of("logs"));
            Files.writeString(logs.resolve("collection-page-leak-" + where + ".log"), text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Rig rig() {
        Rig rig = new Rig().source("scan-api", delivery(12));
        rig.source("depot-api", new io.github.aindriub.dataprism.orchestration.CollectionTruncationTest.Depot("north"),
                "depot-ref");
        return rig;
    }

    private static String body(ContextResponse response) {
        return MAPPER.writeValueAsString(response) + response;
    }

    /** The response body with every next token blanked, so a token anywhere else is still found. */
    private static String withoutNext(ContextResponse response) {
        String body = body(response);
        for (var source : response.sources().values()) {
            for (TruncationMarker marker : source.truncated()) {
                body = body.replace("\"link\":\"" + marker.next().link() + "\"", "\"link\":\"\"");
            }
        }
        return body;
    }

    @Test
    void aTruncatedAndPagedRunLeaksNothing() {
        Rig rig = rig();
        ContextResponse first = rig.root();
        String one = first.sources().get("scan-api").truncated().get(0).next().link();
        ContextResponse second = rig.follow(one);
        String two = second.sources().get("scan-api").truncated().get(0).next().link();

        List<String> secrets = new ArrayList<>(RAW);
        secrets.add(one);
        secrets.add(two);
        assertThat(body(first)).contains(one);
        assertClean("response", withoutNext(first) + withoutNext(second), secrets);
        assertClean("audit", rig.audit.toString(), secrets);
        // The run itself may log nothing, so show that the capture would have seen a line.
        LoggerFactory.getLogger(Rig.class).trace("capture-probe");
        assertThat(logs()).contains("capture-probe");
        assertClean("logs", logs(), secrets);
    }

    @Test
    void theRealKeyIsOnlyInsideTheSealedPayload() {
        Rig rig = rig();
        String token = rig.root().sources().get("scan-api").truncated().get(0).next().link();

        assertThat(token).doesNotContain("subject-secret-1");
        assertThat(new String(java.util.Base64.getUrlDecoder().decode(token), StandardCharsets.ISO_8859_1))
                .doesNotContain("subject-secret-1", "code-3", "Secretname");
        Instant end = Instant.parse("2030-01-01T00:00:00Z");
        LinkOpenResult opened = rig.codec().open(token, new LinkBinding(Rig.SCOPE, "investigator-1", end, end),
                Set.of(LinkRelation.COLLECTION_PAGE));
        CollectionPagePayload payload = (CollectionPagePayload) ((LinkOpenResult.Opened) opened).payload();
        assertThat(new String(payload.key(), StandardCharsets.UTF_8)).isEqualTo("subject-secret-1");
    }

    @Test
    void aRefusedPageRunPutsNeitherTokenNorKeyInItsExceptionAuditOrLog() {
        Rig rig = rig();
        String token = rig.root().sources().get("scan-api").truncated().get(0).next().link();
        rig.data.put("scan-api", delivery(2));

        Throwable drift = catchThrowable(() -> rig.follow(token));
        rig.data.put("scan-api", delivery(12));
        rig.validators.add((tree, prohibited, emitted, context) -> {
            throw new IllegalStateException("validator down");
        });
        Throwable failure = catchThrowable(() -> rig.follow(token));

        List<String> secrets = new ArrayList<>(RAW);
        secrets.add(token);
        StringBuilder chain = new StringBuilder();
        for (Throwable thrown : List.of(drift, failure)) {
            for (Throwable t = thrown; t != null; t = t.getCause()) {
                chain.append(t);
            }
        }
        assertClean("exception", chain.toString(), secrets);
        assertClean("audit", rig.audit.toString(), secrets);
        assertClean("logs", logs(), secrets);
    }
}
