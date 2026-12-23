package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.annotations.InternalIdentifier;
import io.github.aindriub.dataprism.annotations.LlmExposedModel;
import io.github.aindriub.dataprism.connectors.rest.ConfiguredJsonDataSourceAdapter;
import io.github.aindriub.dataprism.connectors.rest.ConfiguredJsonSources;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.util.InvalidUrlException;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What reaches a source, on all three routes, when the path of base-url or of a source's path is encoded. */
class BaseUrlPathTest {

    private static final String SUBJECT = "../%2F?x=1#f{id}";
    private static final String ENCODED = "..%2F%252F%3Fx%3D1%23f%7Bid%7D";

    private final Harness server = new Harness();

    @AfterEach
    void stop() {
        server.close();
    }

    enum Route { RECORD, JSON, INTERFACE }

    // ---- AC1, AC2: the path of base-url ----

    static Stream<Arguments> configuredPaths() {
        return perRoute(new String[][] {
                {"/my%20api", "/my%20api"},
                {"/a%2Fb/c%2fd", "/a%2Fb/c%2fd"},
                {"/%7Eana", "/%7Eana"},
                {"/a%2520b", "/a%2520b"},
                {"/%7Bid%7D", "/%7Bid%7D"},
                {"/my%20api/", "/my%20api"},
                {"/caf\u00e9", "/caf%C3%A9"},
                {"/cafe\u0301", "/cafe%CC%81"},
                {"/caf%C3%A9/\u20ac", "/caf%C3%A9/%E2%82%AC"}});
    }

    static Stream<Arguments> plainPaths() {
        return perRoute(new String[][] {
                {"", ""}, {"/", ""}, {"/api", "/api"}, {"/api/", "/api"}, {"/a//b", "/a/b"}});
    }

    private static Stream<Arguments> perRoute(String[][] rows) {
        return Stream.of(Route.values()).flatMap(route -> Stream.of(rows)
                .map(row -> Arguments.of(route, row[0], row[1])));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource({"configuredPaths", "plainPaths"})
    void theBaseUrlPathArrivesAsConfigured(Route route, String configured, String arrives) {
        Consumer<DataSourceAdapter<?>> call = adapter -> adapter.fetch(DataRequest.of("LOAN", "L-1"));
        switch (route) {
            case RECORD -> declared(Fixtures.RecordLoan.class, configured, call);
            case JSON -> json(configured, "/loans/{subject}", call);
            case INTERFACE -> declared(Fixtures.GetWithPathVariable.class, configured, call);
        }
        assertThat(server.seen).hasSize(1);
        assertThat(server.seen.get(0).rawPath()).isEqualTo(arrives + "/loans/L-1");
    }

    // ---- AC3: the rest of the request ----

    @DataPrismSource(name = "loans")
    interface FormPost {
        @PostExchange(url = "/loans", contentType = "application/x-www-form-urlencoded")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface SpacedUrl {
        @GetExchange("/my%20loans/a b/caf\u00e9/{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    record Rest(String name, Route route, Object declaration, String path, String query, String body) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Arguments> restOfTheRequest() {
        List<Rest> rows = List.of(
                new Rest("record segment", Route.RECORD, Fixtures.RecordLoan.class, "/loans/" + ENCODED, null, ""),
                new Rest("JSON segment", Route.JSON, "/loans/{subject}", "/loans/" + ENCODED, null, ""),
                new Rest("interface segment", Route.INTERFACE, Fixtures.GetWithPathVariable.class,
                        "/loans/" + ENCODED, null, ""),
                new Rest("interface query", Route.INTERFACE, Fixtures.GetWithQueryParam.class, "/loans",
                        "id=" + ENCODED, ""),
                new Rest("interface form", Route.INTERFACE, FormPost.class, "/loans", null, "id=" + ENCODED),
                new Rest("JSON query", Route.JSON, "/loans?id={subject}", "/loans", "id=" + ENCODED, ""),
                new Rest("JSON path text", Route.JSON, "/my loans/caf\u00e9/{subject}",
                        "/my%20loans/caf%C3%A9/" + ENCODED, null, ""),
                new Rest("interface url text", Route.INTERFACE, SpacedUrl.class,
                        "/my%2520loans/a%20b/caf%C3%A9/" + ENCODED, null, ""));
        return Stream.of("/api", "/my%20api").flatMap(base -> rows.stream().map(row -> Arguments.of(base, row)));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("restOfTheRequest")
    void theRestOfTheRequestIsAsBefore(String base, Rest row) {
        Consumer<DataSourceAdapter<?>> call = adapter -> adapter.fetch(DataRequest.of("LOAN", SUBJECT));
        if (row.route() == Route.JSON) {
            json(base, (String) row.declaration(), call);
        } else {
            declared((Class<?>) row.declaration(), base, call);
        }
        assertThat(server.seen).hasSize(1);
        Harness.Seen seen = server.seen.get(0);
        assertThat(seen.rawPath()).isEqualTo(base + row.path());
        assertThat(seen.rawQuery()).isEqualTo(row.query());
        assertThat(seen.body()).isEqualTo(row.body());
    }

    // ---- AC5: an encoded dot segment in base-url ----

    @ParameterizedTest(name = "{0}")
    @MethodSource("recordAndJson")
    void anEncodedDotSegmentInBaseUrlRefusesEachCall(Route route) {
        Consumer<DataSourceAdapter<?>> call = BaseUrlPathTest::assertPathRefused;
        if (route == Route.JSON) {
            json("/x/%2e%2e/y", "/loans/{subject}", call);
        } else {
            declared(Fixtures.RecordLoan.class, "/x/%2e%2e/y", call);
        }
        assertThat(server.seen).isEmpty();
    }

    static Stream<Route> recordAndJson() {
        return Stream.of(Route.RECORD, Route.JSON);
    }

    // ---- AC10: a %XX in path ----

    @LlmExposedModel
    @DataPrismSource(name = "loans", path = "/my%20loans/{subject}")
    record SpaceInPath(@InternalIdentifier String loanId) {
    }

    @LlmExposedModel
    @DataPrismSource(name = "loans", path = "/a%2Fb/c%2fd/{subject}")
    record SlashInPath(@InternalIdentifier String loanId) {
    }

    @LlmExposedModel
    @DataPrismSource(name = "loans", path = "/x/%2e%2e/{subject}")
    record DotInPath(@InternalIdentifier String loanId) {
    }

    /** Holds the text SourceUriFactory puts in the subject's place. */
    @LlmExposedModel
    @DataPrismSource(name = "loans", path = "/xpMarks/my%20loans/{subject}")
    record MarkInPath(@InternalIdentifier String loanId) {
    }

    /** A null {@code arrives} means the call is refused. */
    record Encoded(Route route, Class<?> record, String path, String subject, String arrives, String query) {
        @Override
        public String toString() {
            return route + " " + path + " " + subject;
        }
    }

    static Stream<Encoded> encodedPaths() {
        Stream<Encoded> both = Stream.of(Route.RECORD, Route.JSON).flatMap(route -> Stream.of(
                new Encoded(route, SpaceInPath.class, "/my%20loans/{subject}", "L-1", "/my%20loans/L-1", null),
                new Encoded(route, SlashInPath.class, "/a%2Fb/c%2fd/{subject}", "L-1", "/a%2Fb/c%2fd/L-1", null),
                new Encoded(route, SpaceInPath.class, "/my%20loans/{subject}", SUBJECT, "/my%20loans/" + ENCODED,
                        null),
                new Encoded(route, DotInPath.class, "/x/%2e%2e/{subject}", "L-1", null, null),
                new Encoded(route, SpaceInPath.class, "/my%20loans/{subject}", "%20xpMark0z",
                        "/my%20loans/%2520xpMark0z", null),
                new Encoded(route, MarkInPath.class, "/xpMarks/my%20loans/{subject}", "L-1",
                        "/xpMarks/my%20loans/L-1", null)));
        return Stream.concat(both, Stream.of(
                new Encoded(Route.JSON, null, "/loans?q=a%20b&id={subject}", "L-1", "/loans", "q=a%20b&id=L-1"),
                new Encoded(Route.JSON, null, "/loans/{subject}?rate=5%", "L-1", "/loans/L-1", "rate=5%25")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("encodedPaths")
    void anEncodingInPathIsSentAsWritten(Encoded row) {
        Consumer<DataSourceAdapter<?>> call = row.arrives() == null ? BaseUrlPathTest::assertPathRefused
                : adapter -> adapter.fetch(DataRequest.of("LOAN", row.subject()));
        if (row.route() == Route.JSON) {
            json("", row.path(), call);
        } else {
            declared(row.record(), "", call);
        }
        if (row.arrives() == null) {
            assertThat(server.seen).isEmpty();
            return;
        }
        assertThat(server.seen).hasSize(1);
        assertThat(server.seen.get(0).rawPath()).isEqualTo(row.arrives());
        assertThat(server.seen.get(0).rawQuery()).isEqualTo(row.query());
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "'', my%20loans:v1/{subject}, /my%20loans:v1/L-1",
            "/api/, my%20loans:v1/{subject}, /api/my%20loans:v1/L-1",
            "'', %41b:c/{subject}, /%41b:c/L-1"})
    void aPathWithNoLeadingSlashIsNotReadAsAScheme(String basePath, String path, String arrives) {
        json(basePath, path, adapter -> adapter.fetch(DataRequest.of("LOAN", "L-1")));
        assertThat(server.seen).hasSize(1);
        assertThat(server.seen.get(0).rawPath()).isEqualTo(arrives);
    }

    // ---- a % that starts no %XX, beside one that does ----

    @LlmExposedModel
    @DataPrismSource(name = "loans", path = "/my%a%20loans/{subject}")
    record StrayBeforeEncoding(@InternalIdentifier String loanId) {
    }

    @LlmExposedModel
    @DataPrismSource(name = "loans", path = "/my%2%20loans/{subject}")
    record StrayDigitBeforeEncoding(@InternalIdentifier String loanId) {
    }

    static Stream<Arguments> strayPercents() {
        return Stream.of(StrayBeforeEncoding.class, StrayDigitBeforeEncoding.class)
                .flatMap(record -> recordAndJson().map(route -> Arguments.of(route, record,
                        record.getAnnotation(DataPrismSource.class).path())));
    }

    @ParameterizedTest(name = "{0} {2}")
    @MethodSource("strayPercents")
    void aStrayPercentStillFailsTheCall(Route route, Class<?> record, String path) {
        Consumer<DataSourceAdapter<?>> call = adapter -> assertThatThrownBy(
                () -> adapter.fetch(DataRequest.of("LOAN", "L-1"))).isInstanceOf(InvalidUrlException.class);
        if (route == Route.JSON) {
            json("", path, call);
        } else {
            declared(record, "", call);
        }
        assertThat(server.seen).isEmpty();
    }

    private static void assertPathRefused(DataSourceAdapter<?> adapter) {
        assertThatThrownBy(() -> adapter.fetch(DataRequest.of("LOAN", "L-1")))
                .isInstanceOfSatisfying(SourceCallRefusedException.class,
                        e -> assertThat(e.code()).isEqualTo("SOURCE_PATH_NOT_ALLOWED"));
    }

    private void declared(Class<?> declaration, String basePath, Consumer<DataSourceAdapter<?>> call) {
        server.runner(declaration)
                .withPropertyValues("dataprism.sources.loans.base-url=" + server.baseUrl() + basePath)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    call.accept(context.getBean(DataSourceAdapter.class));
                });
    }

    private void json(String basePath, String path, Consumer<DataSourceAdapter<?>> call) {
        String yaml = """
                json-sources:
                  loans:
                    base-url: "%s"
                    path: "%s"
                    timeout: PT2S
                    model-version: loan-v1
                    subject-json-path: loanId
                    fields:
                      loanId:
                        identifier: true
                """.formatted(server.baseUrl() + basePath, path);
        var source = ConfiguredJsonSources
                .fromYaml(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), true)
                .sources().get("loans");
        call.accept(new ConfiguredJsonDataSourceAdapter(source, RestClient.create()));
    }
}
