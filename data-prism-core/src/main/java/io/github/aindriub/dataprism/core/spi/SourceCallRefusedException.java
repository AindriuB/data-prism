package io.github.aindriub.dataprism.core.spi;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Thrown by an adapter's {@code fetch} to refuse a call before anything is sent. The fan-out records the source
 * as {@code REFUSED} with the code as detail, audits it, and gives the source's circuit breaker no verdict.
 * Only a call refused by Data Prism itself is this type: an upstream failure, or any other exception, stays a
 * failure. The message is {@code CODE: text} and there is never a cause, so no upstream value is carried.
 */
public final class SourceCallRefusedException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private static final Pattern TOKEN = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    private final String code;

    /**
     * @param code    an upper-case token, {@code [A-Z][A-Z0-9_]{0,63}}
     * @param message names the source and the rule, never a request or upstream value
     * @throws NullPointerException     if {@code code} is null
     * @throws IllegalArgumentException if {@code code} is not a token
     */
    public SourceCallRefusedException(String code, String message) {
        super(checked(code) + ": " + message);
        this.code = code;
    }

    private static String checked(String code) {
        Objects.requireNonNull(code, "code");
        if (!TOKEN.matcher(code).matches()) {
            throw new IllegalArgumentException("not a refusal code token");
        }
        return code;
    }

    /** The refusal code. */
    public String code() {
        return code;
    }
}
