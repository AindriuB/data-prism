package io.github.aindriub.dataprism.connectors.rest.declared;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a declared source may put in a header. Credentials go through
 * {@code dataprism.sources.<name>.service-credential-reference} or {@code mtls}, never through source code,
 * so a static header is accepted only if it is on an allowlist (a denylist of credential names is never
 * complete).
 */
final class StaticHeaders {

    /**
     * The static header names a declared source may set, compared case-insensitively and exactly.
     * <ul>
     *   <li>{@code Accept}, {@code Accept-Language}, {@code Content-Type}: content negotiation, carries no secret;</li>
     *   <li>{@code User-Agent}, {@code X-Client-Name}, {@code X-Client-Version}: identify the caller to the source;</li>
     *   <li>{@code Api-Version}, {@code X-Api-Version}: select a version of the source's API.</li>
     * </ul>
     */
    static final Set<String> ALLOWED = Set.of("Accept", "Accept-Language", "Content-Type", "User-Agent",
            "X-Client-Name", "X-Client-Version", "Api-Version", "X-Api-Version");

    private static final Set<String> ALLOWED_LOWER = ALLOWED.stream()
            .map(name -> name.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static final Pattern CREDENTIAL_SCHEME = Pattern.compile(
            "(Basic|Bearer|Digest|Token|AWS4-HMAC-SHA256|Negotiate|NTLM|HOBA|Mutual|SCRAM-SHA-1|SCRAM-SHA-256|"
                    + "vapid|DPoP|ApiKey|Hawk)(\\s|$)", Pattern.CASE_INSENSITIVE);

    private static final Pattern JWT = Pattern.compile(
            "(?<![A-Za-z0-9_-])eyJ[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");

    /** Words that make a header name a credential carrier once it is split into tokens. */
    private static final Set<String> CREDENTIAL_TOKENS = Set.of("authorization", "auth", "cookie", "token",
            "bearer", "jwt", "secret", "password", "passwd", "session", "credential", "credentials", "signature",
            "apikey", "key", "subscription", "access");

    private static final Pattern TOKEN_SPLIT = Pattern.compile("[-_.]|(?<=[a-z])(?=[A-Z])");

    private StaticHeaders() {
    }

    /** Checks every {@code name=value} entry of an exchange annotation's {@code headers}. */
    static void checkStatic(String owner, List<String> entries) {
        for (String entry : entries) {
            int eq = entry.indexOf('=');
            String name = (eq < 0 ? entry : entry.substring(0, eq)).trim();
            String value = eq < 0 ? "" : entry.substring(eq + 1).trim();
            if (!ALLOWED_LOWER.contains(name.toLowerCase(Locale.ROOT))) {
                throw DeclaredSourceRefusal.of(DeclaredSourceRefusal.SOURCE_HEADER_NOT_ALLOWED,
                        owner + " sets a static header that is not on the allowlist: " + safe(name));
            }
            // Spring splits the value on commas before sending, so each element is checked on its own.
            if (hasCredentialElement(value)) {
                throw DeclaredSourceRefusal.of(DeclaredSourceRefusal.SOURCE_HEADER_NOT_ALLOWED,
                        owner + " sets the static header " + safe(name) + " to a value shaped like a credential");
            }
        }
    }

    /** True if any comma-separated element contains a credential scheme or a JWT shape, anywhere in it. */
    static boolean hasCredentialElement(String value) {
        return Arrays.stream(value.split(",", -1)).map(String::trim)
                .anyMatch(element -> CREDENTIAL_SCHEME.matcher(element).find() || JWT.matcher(element).find());
    }

    /** A {@code @RequestHeader} parameter carries the subject id: its name must end in {@code -Id} and name no credential. */
    static void checkSubjectHeaderName(String owner, String name) {
        boolean ok = name.toLowerCase(Locale.ROOT).endsWith("-id");
        for (String token : TOKEN_SPLIT.split(name)) {
            if (CREDENTIAL_TOKENS.contains(token.toLowerCase(Locale.ROOT))) {
                ok = false;
            }
        }
        if (!ok) {
            throw DeclaredSourceRefusal.of(DeclaredSourceRefusal.SOURCE_HEADER_NOT_ALLOWED,
                    owner + " receives the subject id in a header whose name is not acceptable: " + safe(name));
        }
    }

    /** A header name is shown only if it is a plain token; anything else could carry a value. */
    static String safe(String name) {
        return name.matches("[A-Za-z0-9-]{1,64}") ? name : "<not shown>";
    }
}
