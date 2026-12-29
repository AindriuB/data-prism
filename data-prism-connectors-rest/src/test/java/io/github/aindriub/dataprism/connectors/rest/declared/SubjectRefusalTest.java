package io.github.aindriub.dataprism.connectors.rest.declared;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** A subject a declared source cannot send is a refusal of that call; a defect or an upstream failure is not. */
class SubjectRefusalTest {

    static final String HEADER_CODE = "SOURCE_HEADER_NOT_ALLOWED";
    static final String SUBJECT_CODE = "SOURCE_SUBJECT_NOT_ALLOWED";

    /** Set after startup, so the fixture fails for every subject. */
    static volatile boolean brokenConstructor;
    static volatile boolean brokenAccessor;

    static final class AppRejectionException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        AppRejectionException() {
            super("app-message-sentinel");
        }
    }

    /** The subject's prefix chooses how this request record misbehaves. */
    record Query(String loanId) {
        Query {
            if (brokenConstructor) {
                throw new IllegalStateException("broken");
            }
            if (loanId.startsWith("reject")) {
                throw new AppRejectionException();
            }
            if (loanId.startsWith("short")) {
                loanId.substring(1000);
            }
            if (loanId.startsWith("deep")) {
                throw new StackOverflowError();
            }
            if (loanId.startsWith("assert")) {
                throw new AssertionError("defect");
            }
        }

        @Override
        public String loanId() {
            if (brokenAccessor) {
                throw new IllegalStateException("broken");
            }
            if (loanId.startsWith("accessor")) {
                throw new AppRejectionException();
            }
            return loanId;
        }
    }

    @DataPrismSource(name = "loans")
    interface PostQuery {
        @PostExchange("/loans/lookup")
        Fixtures.Loan lookup(@RequestBody Query query);
    }

    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        brokenConstructor = false;
        brokenAccessor = false;
        server.close();
    }

    private void withAdapter(Class<?> declaration, Consumer<DataSourceAdapter<?>> test) {
        server.runner(declaration).run(context -> {
            assertThat(context).hasNotFailed();
            test.accept(context.getBean(DataSourceAdapter.class));
        });
    }

    private static DataRequest subject(String id) {
        return DataRequest.of("LOAN", id);
    }

    private static void assertRefused(DataSourceAdapter<?> adapter, String id, String code) {
        assertThatThrownBy(() -> adapter.fetch(subject(id)))
                .isExactlyInstanceOf(SourceCallRefusedException.class)
                .satisfies(e -> assertThat(((SourceCallRefusedException) e).code()).isEqualTo(code));
    }

    private static void assertNotRefused(DataSourceAdapter<?> adapter, String id) {
        assertThat(catchThrowable(() -> adapter.fetch(subject(id))))
                .isNotNull()
                .isNotInstanceOf(SourceCallRefusedException.class);
    }

    @Test
    void theHeaderPredicateAgreesWithTheJdkClientForEveryChar() {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("https://api.example.invalid/"));
        List<String> differing = new ArrayList<>();
        for (int c = Character.MIN_VALUE; c <= Character.MAX_VALUE; c++) {
            String value = "a" + (char) c + "b";
            boolean jdk = catchThrowable(() -> builder.copy().header("X-Loan-Id", value)) == null;
            if (jdk != OutboundHeaderGuard.isLegalHeaderValue(value)) {
                differing.add(Integer.toHexString(c));
            }
        }
        assertThat(differing).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"L\n1", "L\r1", "L\u00001", "L\u007f1", "L\u01411", "L\ud8001"})
    void anIllegalHeaderSubjectIsRefusedAndNothingIsSent(String id) {
        withAdapter(Fixtures.GetWithHeader.class, adapter -> {
            assertRefused(adapter, id, HEADER_CODE);
            assertThat(server.seen).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"L-1", "L\t1"})
    void aLegalHeaderSubjectIsStillSent(String id) {
        withAdapter(Fixtures.GetWithHeader.class, adapter -> {
            adapter.fetch(subject(id));
            assertThat(server.seen).singleElement()
                    // The in-test server reads a tab in a header as a space.
                    .satisfies(seen -> assertThat(seen.headers().getFirst("X-Loan-Id"))
                            .isEqualTo(id.replace('\t', ' ')));
        });
    }

    @ParameterizedTest
    @CsvSource({"reject-1", "short-1", "deep-1", "accessor-1"})
    void aSubjectTheRequestRecordRejectsIsRefusedAndNothingIsSent(String id) {
        withAdapter(PostQuery.class, adapter -> {
            assertRefused(adapter, id, SUBJECT_CODE);
            assertThat(server.seen).isEmpty();
            adapter.fetch(subject("L-1"));
            assertThat(server.seen).singleElement()
                    .satisfies(seen -> assertThat(seen.body()).contains("\"L-1\""));
        });
    }

    @Test
    void aConstructorThatFailsForEverySubjectAfterStartupIsNotARefusal() {
        withAdapter(PostQuery.class, adapter -> {
            brokenConstructor = true;
            assertNotRefused(adapter, "L-1");
            assertThat(server.seen).isEmpty();
        });
    }

    @Test
    void anAccessorThatFailsForEverySubjectAfterStartupIsNotARefusal() {
        withAdapter(PostQuery.class, adapter -> {
            brokenAccessor = true;
            assertNotRefused(adapter, "L-1");
            assertThat(server.seen).isEmpty();
        });
    }

    @Test
    void anAssertionErrorFromTheConstructorIsNotARefusal() {
        withAdapter(PostQuery.class, adapter -> {
            assertNotRefused(adapter, "assert-1");
            assertThat(server.seen).isEmpty();
        });
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"500|{}", "200|not json"})
    void aFailureAfterSendingIsNotARefusal(int status, String body) {
        withAdapter(PostQuery.class, adapter -> {
            server.status = status;
            server.responseBody = body;
            assertNotRefused(adapter, "L-1");
            assertThat(server.seen).hasSize(1);
        });
    }

    @ParameterizedTest
    @CsvSource({"header,subject-sentinel", "constructor,reject-subject-sentinel", "accessor,accessor-subject-sentinel"})
    void aRefusalSaysNothingAboutTheSubjectOrTheApplicationException(String route, String stem) {
        boolean header = route.equals("header");
        String id = header ? stem + "\n" : stem;
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Logger ours = (Logger) LoggerFactory.getLogger("io.github.aindriub");
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        withAdapter(header ? Fixtures.GetWithHeader.class : PostQuery.class, adapter -> {
            Level rootLevel = root.getLevel();
            Level ourLevel = ours.getLevel();
            root.setLevel(Level.INFO);
            ours.setLevel(Level.TRACE);
            logs.start();
            root.addAppender(logs);
            try {
                Throwable refusal = catchThrowable(() -> adapter.fetch(subject(id)));
                assertThat(refusal).isExactlyInstanceOf(SourceCallRefusedException.class).hasNoCause();
                assertThat(refusal.getMessage()).doesNotContain(stem, "app-message-sentinel", "AppRejection");
                // Controls: one line at each level the check covers, ours at TRACE and the rest at INFO.
                LoggerFactory.getLogger(adapter.getClass()).trace("control-line");
                LoggerFactory.getLogger(org.springframework.web.client.RestClient.class).info("control-line-outside");
                assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                        .contains("control-line", "control-line-outside");
                assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? ""
                                : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                        .doesNotContain(stem, "app-message-sentinel", "AppRejection"));
            } finally {
                root.detachAppender(logs);
                root.setLevel(rootLevel);
                ours.setLevel(ourLevel);
            }
        });
    }
}
