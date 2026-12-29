package io.github.aindriub.dataprism.connectors.rest.declared;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.github.aindriub.dataprism.annotations.DataPrismSource;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.SourceOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** A declared source refuses a subject that would reach it altered, and serves every other one unchanged. */
class AlteredSubjectDeclaredTest {

    private static final String HEADER_CODE = "SOURCE_HEADER_NOT_ALLOWED";
    private static final String SUBJECT_CODE = "SOURCE_SUBJECT_NOT_ALLOWED";

    @DataPrismSource(name = "loans")
    interface Header {
        @GetExchange("/loans/by-header")
        Fixtures.Loan lookup(@RequestHeader("X-Loan-Id") String id);
    }

    @DataPrismSource(name = "loans")
    interface Path {
        @GetExchange("/loans/{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface Query {
        @GetExchange("/loans")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface Form {
        @PostExchange(url = "/loans/lookup", contentType = "application/x-www-form-urlencoded")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface PlainUndeclared {
        @PostExchange("/loans/lookup")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface PlainNoCharset {
        @PostExchange(url = "/loans/lookup", contentType = "text/plain")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface PlainUtf8 {
        @PostExchange(url = "/loans/lookup", contentType = "text/plain;charset=UTF-8")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface PlainAscii {
        @PostExchange(url = "/loans/lookup", contentType = "text/plain;charset=US-ASCII")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface PlainShiftJis {
        @PostExchange(url = "/loans/lookup", contentType = "text/plain;charset=Shift_JIS")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface PlainEucJp {
        @PostExchange(url = "/loans/lookup", contentType = "text/plain;charset=EUC-JP")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface JsonRecord {
        @PostExchange(url = "/loans/lookup", contentType = "application/json")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface Utf16Record {
        @PostExchange(url = "/loans/lookup", contentType = "application/json;charset=UTF-16BE")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface PathNotInUrl {
        @GetExchange("/loans")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface PathInFragment {
        @GetExchange("/loans#{id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface PathInQuery {
        @GetExchange("/loans?ref={id}")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface JsonStringBody {
        @PostExchange(url = "/loans/lookup", contentType = "application/json")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface FormStringBody {
        @PostExchange(url = "/loans/lookup", contentType = "application/x-www-form-urlencoded")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface XmlStringBody {
        @PostExchange(url = "/loans/lookup", contentType = "application/xml")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface JsonHeadersStringBody {
        @PostExchange(url = "/loans/lookup", headers = "Content-Type=application/json")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    @DataPrismSource(name = "loans")
    interface FormCharset {
        @PostExchange(url = "/loans/lookup", contentType = "application/x-www-form-urlencoded;charset=UTF-8")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface FormOtherParameter {
        @PostExchange(url = "/loans/lookup", contentType = "application/x-www-form-urlencoded;v=1")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface FormCharsetHeader {
        @PostExchange(url = "/loans/lookup", headers = "Content-Type=application/x-www-form-urlencoded;charset=UTF-8")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface FormCharsetSecondValue {
        @PostExchange(url = "/loans/lookup", contentType = "application/json",
                headers = "Content-Type=application/x-www-form-urlencoded;charset=UTF-8")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface MultipartForm {
        @PostExchange(url = "/loans/lookup", contentType = "multipart/form-data")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface FormUpperCaseHeader {
        @PostExchange(url = "/loans/lookup", headers = "Content-Type=Application/X-WWW-Form-Urlencoded;charset=UTF-8")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface FormSpacedHeader {
        @PostExchange(url = "/loans/lookup", headers = "Content-Type=application/x-www-form-urlencoded ;charset=UTF-8")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface MultipartUpperCaseHeader {
        @PostExchange(url = "/loans/lookup", headers = "Content-Type=Multipart/Form-Data")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface JsonUsAscii {
        @PostExchange(url = "/loans/lookup", contentType = "application/json;charset=US-ASCII")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface JsonAsciiAlias {
        @PostExchange(url = "/loans/lookup", contentType = "application/json;charset=ascii")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface HalUsAscii {
        @PostExchange(url = "/loans/lookup", contentType = "application/hal+json;charset=US-ASCII")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface YamlUsAscii {
        @PostExchange(url = "/loans/lookup", contentType = "application/yaml;charset=US-ASCII")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface UsAsciiSecondValue {
        @PostExchange(url = "/loans/lookup", contentType = "application/json",
                headers = "Content-Type=application/json;charset=US-ASCII")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface UsAsciiWithUnreadableValue {
        @PostExchange(url = "/loans/lookup", contentType = "application/json;charset=US-ASCII",
                headers = "Content-Type=application/json;charset=nope-1")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface PathWithFormType {
        @PostExchange(url = "/loans/{id}", headers = "Content-Type=application/x-www-form-urlencoded")
        Fixtures.Loan lookup(@PathVariable("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface QueryWithSemicolonsType {
        @PostExchange(url = "/loans", contentType = "application/json", headers = "Content-Type=;;")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface QueryWithJsonType {
        @PostExchange(url = "/loans", headers = "Content-Type=application/json")
        Fixtures.Loan lookup(@RequestParam("id") String id);
    }

    @DataPrismSource(name = "loans")
    interface Latin1SecondValue {
        @PostExchange(url = "/loans/lookup", contentType = "application/json",
                headers = "Content-Type=application/json;charset=ISO-8859-1")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface UnreadableSecondValue {
        @PostExchange(url = "/loans/lookup", contentType = "application/json",
                headers = "Content-Type=application/json;charset=nope-1")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface Utf8SecondValue {
        @PostExchange(url = "/loans/lookup", contentType = "application/json",
                headers = "Content-Type=application/json;charset=UTF-8")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface HalRecord {
        @PostExchange(url = "/loans/lookup", contentType = "application/hal+json")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface Utf8Record {
        @PostExchange(url = "/loans/lookup", contentType = "application/json;charset=UTF-8")
        Fixtures.Loan lookup(@RequestBody Fixtures.LoanQuery query);
    }

    @DataPrismSource(name = "loans")
    interface TwoTypesStringBody {
        @PostExchange(url = "/loans/lookup", contentType = "text/plain", headers = "Content-Type=application/json")
        Fixtures.Loan lookup(@RequestBody String id);
    }

    /** One received request, byte for byte: the head as ISO-8859-1, so each byte is one char. */
    private record Received(String head, byte[] body) {

        String header(String name) {
            for (String line : head.split("\r\n")) {
                if (line.regionMatches(true, 0, name + ": ", 0, name.length() + 2)) {
                    return line.substring(name.length() + 2);
                }
            }
            return null;
        }

        /** The request target of the request line. */
        String target() {
            return head.split("\r\n")[0].split(" ")[1];
        }

        Charset charset() {
            Matcher named = Pattern.compile("charset=([^;]+)").matcher(header("Content-Type"));
            if (named.find()) {
                return Charset.forName(named.group(1));
            }
            return header("Content-Type").startsWith("application/json")
                    ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;
        }

        String text() {
            return new String(body, charset());
        }
    }

    /** A loopback source that keeps the raw bytes, tabs and outer spaces included. */
    private static final class RawServer implements AutoCloseable {

        final List<Received> received = new CopyOnWriteArrayList<>();
        private final ServerSocket socket;

        RawServer() {
            try {
                socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            Thread.ofVirtual().start(this::serve);
        }

        private void serve() {
            while (!socket.isClosed()) {
                try (Socket connection = socket.accept()) {
                    InputStream in = connection.getInputStream();
                    ByteArrayOutputStream head = new ByteArrayOutputStream();
                    while (!head.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) {
                        int next = in.read();
                        if (next < 0) {
                            break;
                        }
                        head.write(next);
                    }
                    String text = head.toString(StandardCharsets.ISO_8859_1);
                    received.add(new Received(text, body(text, in)));
                    byte[] out = Harness.LOAN_JSON.getBytes(StandardCharsets.UTF_8);
                    connection.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                            + "Connection: close\r\nContent-Length: " + out.length + "\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    connection.getOutputStream().write(out);
                    connection.getOutputStream().flush();
                } catch (IOException e) {
                    // Closing the server ends the loop; a broken exchange fails the client's call.
                }
            }
        }

        /** A record body is sent chunked, a String body with a Content-Length. */
        private static byte[] body(String head, InputStream in) throws IOException {
            Matcher length = Pattern.compile("(?i)\r\ncontent-length: (\\d+)").matcher(head);
            if (length.find()) {
                return in.readNBytes(Integer.parseInt(length.group(1)));
            }
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            if (head.toLowerCase(Locale.ROOT).contains("\r\ntransfer-encoding: chunked")) {
                for (int size = Integer.parseInt(line(in), 16); size > 0; size = Integer.parseInt(line(in), 16)) {
                    body.write(in.readNBytes(size));
                    line(in);
                }
                line(in);
            }
            return body.toByteArray();
        }

        private static String line(InputStream in) throws IOException {
            StringBuilder line = new StringBuilder();
            for (int next = in.read(); next >= 0 && next != '\n'; next = in.read()) {
                line.append((char) next);
            }
            return line.toString().strip();
        }

        @Override
        public void close() {
            try {
                socket.close();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        String baseUrl() {
            return "http://127.0.0.1:" + socket.getLocalPort();
        }
    }

    private final RawServer server = new RawServer();

    @AfterEach
    void stop() {
        server.close();
    }

    private ApplicationContextRunner runner(Class<?> declaration) {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.addBeanFactoryPostProcessor(new DeclaredSourcesRegistrar(
                        context.getEnvironment(), context, List.of(declaration), null)))
                .withPropertyValues("dataprism.transport.fixture-development=true",
                        "dataprism.sources.loans.base-url=" + server.baseUrl(),
                        "dataprism.sources.loans.timeout=2s");
    }

    private void withAdapter(Class<?> declaration, Consumer<DataSourceAdapter<?>> test) {
        runner(declaration).run(context -> {
            assertThat(context).hasNotFailed();
            test.accept(context.getBean(DataSourceAdapter.class));
        });
    }

    private static DataRequest subject(String id) {
        return DataRequest.of("LOAN", id);
    }

    private void assertRefused(Class<?> declaration, String id, String code) {
        withAdapter(declaration, adapter -> {
            assertThatThrownBy(() -> adapter.fetch(subject(id)))
                    .isExactlyInstanceOf(SourceCallRefusedException.class)
                    .satisfies(e -> assertThat(((SourceCallRefusedException) e).code()).isEqualTo(code));
            assertThat(server.received).isEmpty();
        });
    }

    private void assertServed(Class<?> declaration, String id, Function<Received, String> decoded) {
        withAdapter(declaration, adapter -> {
            adapter.fetch(subject(id));
            assertThat(server.received).singleElement()
                    .satisfies(request -> assertThat(decoded.apply(request)).isEqualTo(id));
        });
    }

    private static String headerSubject(Received request) {
        return request.header("X-Loan-Id");
    }

    private static String queryValue(String encoded) {
        return URLDecoder.decode(encoded.substring(encoded.indexOf('=') + 1), StandardCharsets.UTF_8);
    }

    private static String recordSubject(Received request) {
        return JsonMapper.shared().readTree(request.text()).get("loanId").asString();
    }

    // ---- AC2 ----

    @ParameterizedTest
    @CsvSource(ignoreLeadingAndTrailingWhitespace = false, delimiter = '|', value = {
            " L1", "L1 ", "\tL1", "L1\t", "L\u00801", "L\u00e91", "L\u00ff1"})
    void aHeaderSubjectThatWouldArriveAlteredIsRefused(String id) {
        assertRefused(Header.class, id, HEADER_CODE);
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '\'', delimiter = '|', value = {"L 1", "L\t1", "L~1", "\"L\\1\""})
    void anOrdinaryHeaderSubjectArrivesUnchanged(String id) {
        assertServed(Header.class, id, AlteredSubjectDeclaredTest::headerSubject);
    }

    @Test
    void everyLatin1CharIsEitherRefusedOrServedUnchanged() {
        withAdapter(Header.class, adapter -> {
            List<String> altered = new ArrayList<>();
            for (char c = 0; c <= 0xff; c++) {
                for (String id : List.of(c + "L1", "L" + c + "1", "L1" + c)) {
                    server.received.clear();
                    Throwable thrown = catchThrowable(() -> adapter.fetch(subject(id)));
                    boolean ok = thrown == null
                            ? server.received.size() == 1 && id.equals(headerSubject(server.received.get(0)))
                            : thrown.getClass() == SourceCallRefusedException.class && server.received.isEmpty();
                    if (!ok) {
                        altered.add("U+" + Integer.toHexString(c) + " at " + id.indexOf(c));
                    }
                }
            }
            assertThat(altered).isEmpty();
        });
    }

    // ---- AC3 ----

    @ParameterizedTest
    @CsvSource({"path,L\uD8001", "path,L\uDC001", "query,L\uD8001", "query,L\uDC001",
            "form,L\uD8001", "form,L\uDC001"})
    void anIllFormedPathQueryOrFormSubjectIsRefused(String route, String id) {
        assertRefused(Map.of("path", Path.class, "query", Query.class, "form", Form.class).get(route),
                id, SUBJECT_CODE);
    }

    @ParameterizedTest
    @CsvSource({"path", "query", "form"})
    void aNonAsciiPathQueryOrFormSubjectArrivesUnchanged(String route) {
        String id = " L\u00e9+1&\uD83D\uDE00 ";
        switch (route) {
            case "path" -> assertServed(Path.class, id, request -> URLDecoder.decode(
                    request.target().substring("/loans/".length()).replace("+", "%2B"), StandardCharsets.UTF_8));
            case "query" -> assertServed(Query.class, id, request -> queryValue(request.target()));
            default -> assertServed(Form.class, id,
                    request -> queryValue(new String(request.body(), StandardCharsets.US_ASCII)));
        }
    }

    // ---- AC4 ----

    @ParameterizedTest
    @CsvSource({
            "undeclared,L\u00e91,true", "undeclared,L\u01411,false", "undeclared,L\uD83D\uDE00,false",
            "plain,L\u00e91,true", "plain,L\u01411,false",
            "utf8,L\u01411,true", "utf8,L\uD8001,false",
            "ascii,L\u00e91,false",
            "sjis,L\u00a51,false", "sjis,L\\1,true", "sjis,L\u65e51,true",
            "eucjp,L\u203e1,false"})
    void aStringBodyIsRefusedExactlyWhenItsCharsetWouldNotKeepTheSubject(String type, String id, boolean served) {
        Class<?> declaration = Map.of("undeclared", PlainUndeclared.class, "plain", PlainNoCharset.class,
                "utf8", PlainUtf8.class, "ascii", PlainAscii.class,
                "sjis", PlainShiftJis.class, "eucjp", PlainEucJp.class).get(type);
        if (served) {
            assertServed(declaration, id, Received::text);
        } else {
            assertRefused(declaration, id, SUBJECT_CODE);
        }
    }

    // ---- AC5 ----

    @ParameterizedTest
    @CsvSource({"L\uD8001", "L\uD83D\uDE00"})
    void aUtf8JsonRecordBodyCarriesTheSubjectUnchanged(String id) {
        assertServed(JsonRecord.class, id, AlteredSubjectDeclaredTest::recordSubject);
    }

    @Test
    void aUtf16JsonRecordBodyRefusesALoneSurrogate() {
        assertRefused(Utf16Record.class, "L\uD8001", SUBJECT_CODE);
    }

    // ---- AC6 ----

    private void assertStartupRefused(Class<?> declaration, String... named) {
        runner(declaration).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .hasMessageStartingWith("INVALID_DECLARED_SOURCE: ")
                    .hasMessageContainingAll(named);
        });
        assertThat(server.received).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"notInUrl", "fragment"})
    void aPathVariableThatNeverReachesTheRequestRefusesStartup(String url) {
        assertStartupRefused(url.equals("fragment") ? PathInFragment.class : PathNotInUrl.class, "@PathVariable");
    }

    @Test
    void aPathVariableInTheQueryStartsAndIsServed() {
        assertServed(PathInQuery.class, "L-1", request -> queryValue(request.target()));
    }

    @ParameterizedTest
    @CsvSource({"json", "form", "xml", "headers"})
    void aStringBodyThatIsNotPlainTextRefusesStartup(String type) {
        assertStartupRefused(Map.of("json", JsonStringBody.class, "form", FormStringBody.class,
                "xml", XmlStringBody.class, "headers", JsonHeadersStringBody.class).get(type),
                "a record body for JSON", "@RequestParam for form data");
    }

    @Test
    void aRecordBodyCarriesADocumentShapedSubjectAsOneValue() {
        assertServed(JsonRecord.class, "{\"loanId\":\"L-2\"}", AlteredSubjectDeclaredTest::recordSubject);
    }

    // ---- task 330: a declaration that would send other than its Content-Type says ----

    @ParameterizedTest
    @CsvSource({"charset", "other-parameter", "header", "second-value", "multipart", "header-case", "header-space",
            "header-multipart-case"})
    void aFormSubjectThatWouldGoInTheUrlRefusesStartup(String row) {
        assertStartupRefused(Map.of("charset", FormCharset.class,
                "other-parameter", FormOtherParameter.class, "header", FormCharsetHeader.class,
                "second-value", FormCharsetSecondValue.class, "multipart", MultipartForm.class,
                "header-case", FormUpperCaseHeader.class, "header-space", FormSpacedHeader.class,
                "header-multipart-case", MultipartUpperCaseHeader.class).get(row),
                "would go in the URL");
    }

    @ParameterizedTest
    @CsvSource({"us-ascii", "alias", "hal", "yaml", "second-value", "beside-unreadable"})
    void aRecordBodyLabelledUsAsciiRefusesStartup(String row) {
        assertStartupRefused(Map.of("us-ascii", JsonUsAscii.class, "alias", JsonAsciiAlias.class,
                "hal", HalUsAscii.class, "yaml", YamlUsAscii.class,
                "second-value", UsAsciiSecondValue.class, "beside-unreadable", UsAsciiWithUnreadableValue.class)
                .get(row), "written as UTF-8");
    }

    @ParameterizedTest
    @CsvSource({"latin1,8859", "unreadable,nope-1"})
    void aRecordBodyWhoseContentTypesDisagreeRefusesStartup(String row, String value) {
        Class<?> declaration = row.equals("latin1") ? Latin1SecondValue.class : UnreadableSecondValue.class;
        runner(declaration).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .hasMessageStartingWith("INVALID_DECLARED_SOURCE: ")
                    .hasMessageContaining("disagree on the charset");
            for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
                assertThat(String.valueOf(t.getMessage())).doesNotContain(value);
            }
        });
        assertThat(server.received).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"path-with-form-type", "query-with-json-type", "query-with-semicolons-type"})
    void aSubjectInTheUrlStartsUnlessItIsAParameterDeclaredAsAForm(String row) {
        withAdapter(Map.of("path-with-form-type", PathWithFormType.class,
                "query-with-json-type", QueryWithJsonType.class,
                "query-with-semicolons-type", QueryWithSemicolonsType.class).get(row),
                adapter -> assertThat(adapter).isNotNull());
    }

    @Test
    void aRecordBodyWithTwoContentTypesThatAgreeStarts() {
        withAdapter(Utf8SecondValue.class, adapter -> assertThat(adapter).isNotNull());
    }

    @ParameterizedTest
    @CsvSource({"hal", "utf8"})
    void anotherUtf8JsonRecordBodyCarriesALoneSurrogate(String row) {
        assertServed(row.equals("hal") ? HalRecord.class : Utf8Record.class, "L\uD8001",
                AlteredSubjectDeclaredTest::recordSubject);
    }

    @Test
    void aStringBodyWithASecondContentTypeRefusesStartup() {
        assertStartupRefused(TwoTypesStringBody.class, "a record body for JSON");
    }

    // ---- AC7 ----

    private record Refusal(Class<?> declaration, String suffix) {
    }

    @Test
    void noRefusalOfAnyBindingKindShowsTheSubject() throws ClassNotFoundException {
        Map<String, Refusal> rows = Map.of(
                "Header", new Refusal(Header.class, "\u00e9"),
                "Path", new Refusal(Path.class, "\uD800"),
                "QueryOrForm", new Refusal(Query.class, "\uD800"),
                "StringBody", new Refusal(PlainUndeclared.class, "\u0141"),
                "RecordBody", new Refusal(Utf16Record.class, "\uD800"));
        Class<?>[] kinds = Class.forName(OutboundHeaderGuard.class.getName() + "$Binding").getPermittedSubclasses();
        assertThat(rows.keySet())
                .isEqualTo(Arrays.stream(kinds).map(Class::getSimpleName).collect(Collectors.toSet()));

        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Logger ours = (Logger) LoggerFactory.getLogger("io.github.aindriub");
        rows.values().forEach(row -> withAdapter(row.declaration(), adapter -> {
            Level rootLevel = root.getLevel();
            Level ourLevel = ours.getLevel();
            ListAppender<ILoggingEvent> logs = new ListAppender<>();
            root.setLevel(Level.INFO);
            ours.setLevel(Level.TRACE);
            logs.start();
            root.addAppender(logs);
            try {
                Throwable refusal = catchThrowable(
                        () -> adapter.fetch(subject("subject-sentinel" + row.suffix())));
                assertThat(refusal).isExactlyInstanceOf(SourceCallRefusedException.class).hasNoCause();
                assertThat(refusal.getMessage()).doesNotContain("subject-sentinel");
                // Controls: one line at each level the check covers, ours at TRACE and the rest at INFO.
                LoggerFactory.getLogger(adapter.getClass()).trace("control-line");
                LoggerFactory.getLogger(org.springframework.web.client.RestClient.class).info("control-line-outside");
                assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                        .contains("control-line", "control-line-outside");
                assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? ""
                                : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                        .doesNotContain("subject-sentinel"));
            } finally {
                root.detachAppender(logs);
                root.setLevel(rootLevel);
                ours.setLevel(ourLevel);
            }
        }));
    }

    // ---- AC8 ----

    @Test
    void refusalsByAHeaderSourceNeverOpenTheBreaker() {
        int threshold = 3;
        SourceCircuitBreaker breaker = new SourceCircuitBreaker(threshold, Duration.ofMinutes(5), Clock.systemUTC());
        SourceFanOut fanOut = new SourceFanOut(breaker, Clock.systemUTC(), SourceFanOutOptions.defaults());
        withAdapter(Header.class, adapter -> {
            for (int i = 0; i < 3 * threshold; i++) {
                SourceOutcome outcome = fanOut.fetchAll(List.of(adapter), Map.of("loans", subject("L\u00e91")),
                        RequestLimits.DEFAULT).get(0).outcome();
                assertThat(outcome.status()).isEqualTo(SourceOutcome.Status.REFUSED);
                assertThat(outcome.detail()).isEqualTo(HEADER_CODE);
            }
            assertThat(server.received).isEmpty();
            fanOut.fetchAll(List.of(adapter), Map.of("loans", subject("L-1")), RequestLimits.DEFAULT);
            assertThat(server.received).hasSize(1);
        });
    }
}
