package io.github.aindriub.dataprism.connectors.rest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class RestSourceTest {

    private static RestDataSourceAdapter<String> adapter(String base, String path) {
        return new RestDataSourceAdapter<>(
                new RestSource("s", URI.create(base), path, Duration.ofSeconds(2)),
                RestClient.create(), String.class);
    }

    @Test
    @DisplayName("a subject id becomes one encoded path segment")
    void subjectIsASinglePathSegment() {
        assertThat(adapter("https://customer.internal", "/customers/{subject}").uriFor("123"))
                .hasToString("https://customer.internal/customers/123");
    }

    @Test
    @DisplayName("a hostile subject id cannot escape the configured path")
    void hostileSubjectCannotEscape() {
        var a = adapter("https://customer.internal", "/customers/{subject}");

        // Traversal: must stay inside /customers, not climb to /admin.
        assertThat(a.uriFor("../../admin").toString())
                .startsWith("https://customer.internal/customers/")
                .doesNotContain("/admin");

        // A query string: must not start one.
        assertThat(a.uriFor("1?role=admin").toString())
                .startsWith("https://customer.internal/customers/")
                .doesNotContain("?role=");

        // A fragment, and an attempt at a second path segment.
        assertThat(a.uriFor("1#x").toString()).doesNotContain("#x");
        assertThat(a.uriFor("a/b").toString()).doesNotContain("/customers/a/b");

        // The host is configuration and stays configuration.
        assertThat(a.uriFor("evil.example.com/x").getHost()).isEqualTo("customer.internal");
    }

    @Test
    @DisplayName("a source with no HTTP scheme or no host is refused at construction")
    void refusesNonHttpSources() {
        // file: and jar: are the shapes that turn an SSRF into a local read.
        assertThatThrownBy(() -> new RestSource("s", URI.create("file:///etc/passwd"),
                "/x/{subject}", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("non-HTTP");

        assertThatThrownBy(() -> new RestSource("s", URI.create("https:///nohost"),
                "/x/{subject}", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no host");
    }

    @Test
    @DisplayName("a path template must name the subject exactly once")
    void pathTemplateMustNameTheSubjectOnce() {
        assertThatThrownBy(() -> new RestSource("s", URI.create("https://h"),
                "/customers", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("{subject}");

        // Two substitution points make it ambiguous which part a caller steers.
        assertThatThrownBy(() -> new RestSource("s", URI.create("https://h"),
                "/{subject}/x/{subject}", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly once");
    }

    @Test
    @DisplayName("sources load from YAML, and a malformed one fails at startup")
    void loadsFromYaml() {
        var config = RestSources.fromYaml(new ByteArrayInputStream("""
                sources:
                  customer-api:
                    base-url: https://customer.internal
                    path: /customers/{subject}
                    timeout: PT2S
                  account-api:
                    base-url: https://account.internal
                    path: /accounts/by-customer/{subject}
                """.getBytes(StandardCharsets.UTF_8)));
        var sources = config.sources();

        assertThat(sources).containsOnlyKeys("customer-api", "account-api");
        assertThat(sources.get("customer-api").timeout()).isEqualTo(Duration.ofSeconds(2));
        // An unstated timeout gets a default rather than none.
        assertThat(sources.get("account-api").timeout()).isEqualTo(Duration.ofSeconds(3));
        // No `tls:` block: sources stay permissive, and none require https.
        assertThat(config.tlsConfigured()).isFalse();
        assertThat(sources.get("customer-api").requireHttps()).isFalse();

        // A source that silently did not exist would look like a subject the
        // system genuinely does not hold, so this has to fail loudly.
        assertThatThrownBy(() -> RestSources.fromYaml(new ByteArrayInputStream("""
                sources:
                  broken: { path: "/x/{subject}" }
                """.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no base-url");

        assertThatThrownBy(() -> RestSources.fromYaml(new ByteArrayInputStream("""
                sources:
                  broken: { base-url: "https://h", path: "/x/{subject}", timeout: "2 seconds" }
                """.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ISO-8601");
    }

    @Test
    @DisplayName("a `tls:` block configures TlsSettings and makes every source require https")
    void tlsBlockIsParsedAndAppliedToSources() {
        String var = "DATA_PRISM_TEST_TLS_PASSWORD";
        assertThat(System.getenv(var)).as("test relies on the module POM's surefire env config").isNotNull();

        var config = RestSources.fromYaml(new ByteArrayInputStream(("""
                tls:
                  key-store: keystore.p12
                  key-store-password-env: %s
                  trust-store: truststore.p12
                  trust-store-password-env: %s
                  store-type: PKCS12
                sources:
                  customer-api:
                    base-url: https://customer.internal
                    path: /customers/{subject}
                """.formatted(var, var)).getBytes(StandardCharsets.UTF_8)));

        assertThat(config.tlsConfigured()).isTrue();
        assertThat(config.tls().storeType()).isEqualTo("PKCS12");
        assertThat(config.sources().get("customer-api").requireHttps()).isTrue();

        // An http source under a tls: block is refused, naming the source.
        assertThatThrownBy(() -> RestSources.fromYaml(new ByteArrayInputStream(("""
                tls:
                  key-store: keystore.p12
                  key-store-password-env: %s
                  trust-store: truststore.p12
                  trust-store-password-env: %s
                  store-type: PKCS12
                sources:
                  customer-api:
                    base-url: http://customer.internal
                    path: /customers/{subject}
                """.formatted(var, var)).getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("customer-api")
                .hasMessageContaining("https");
    }

    @Test
    @DisplayName("an unparseable `tls:` block names the offending key")
    void tlsBlockRejectsMissingKeys() {
        assertThatThrownBy(() -> RestSources.fromYaml(new ByteArrayInputStream("""
                tls:
                  key-store: keystore.p12
                sources:
                  customer-api:
                    base-url: https://customer.internal
                    path: /customers/{subject}
                """.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("key-store-password-env");
    }

    static Stream<Arguments> pathsOutsideBaseUrl() {
        String bare = "https://api.example.invalid";
        String named = "https://api.example.invalid/PLANTED";
        return Stream.of(
                arguments(bare, "http://other.example.invalid/PLANTED/{subject}"),
                arguments(bare, "HTTPS://other.example.invalid/PLANTED/{subject}"),
                arguments(bare, "https://{subject}/PLANTED"),
                arguments(bare, "http:/PLANTED/{subject}"),
                arguments(bare, "loans:PLANTED/{subject}"),
                arguments(bare, "http://api.example.invalid/PLANTED/{subject}"),
                arguments(named, "https://api.example.invalid/other-PLANTED/{subject}"),
                arguments(named, "//other.example.invalid/PLANTED/{subject}"),
                arguments(named, "//user:PLANTED{subject}@"),
                arguments(named, "/PLANTED#{subject}"),
                arguments(named, "/PLANTED/{region}/{subject}"),
                arguments(named, "/PLANTED/{{subject}}"),
                arguments(named, "/PLANTED?where={\"id\":\"{subject}\"}"),
                arguments(named, "PLANTED/{subject}"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("pathsOutsideBaseUrl")
    @DisplayName("a path that is not a path under base-url is refused without showing it")
    void refusesAPathOutsideBaseUrl(String base, String path) {
        assertThatThrownBy(() -> new RestSource("customers", URI.create(base), path, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source customers")
                .hasMessageNotContaining("PLANTED")
                .hasNoCause();
    }

    @Test
    @DisplayName("a source loaded from YAML with a full URL as its path is refused the same way")
    void yamlRefusesAFullUrlAsPath() {
        assertThatThrownBy(() -> RestSources.fromYaml(new ByteArrayInputStream("""
                sources:
                  customers:
                    base-url: https://api.example.invalid
                    path: http://other.example.invalid/PLANTED/{subject}
                """.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("source customers")
                .hasMessageNotContaining("PLANTED")
                .hasNoCause();
    }

    static Stream<Arguments> pathsUnderBaseUrl() {
        String bare = "https://api.example.invalid";
        String named = "https://api.example.invalid/v1";
        return Stream.of(
                arguments(named, "/customers?id={subject}", named + "/customers?id=C-1"),
                arguments(named, "/customers/{subject}#part", named + "/customers/C-1#part"),
                arguments(named, "/Customers('{subject}')", named + "/Customers('C-1')"),
                arguments(named, "/a:b/{subject}", named + "/a:b/C-1"),
                arguments(named, "/search?opts={}&id={subject}", named + "/search?opts=%7B%7D&id=C-1"),
                arguments(named, "/customers/{subject}?back=https://x.example.invalid/",
                        named + "/customers/C-1?back=https://x.example.invalid/"),
                arguments(named, "?id={subject}", named + "?id=C-1"),
                arguments(bare, "customers/{subject}", bare + "/customers/C-1"),
                arguments(named + "/", "customers/{subject}", named + "/customers/C-1"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("pathsUnderBaseUrl")
    @DisplayName("a path under base-url is accepted and sends the URL it did")
    void acceptsAPathUnderBaseUrl(String base, String path, String sent) {
        assertThat(adapter(base, path).uriFor("C-1")).hasToString(sent);
    }
}
