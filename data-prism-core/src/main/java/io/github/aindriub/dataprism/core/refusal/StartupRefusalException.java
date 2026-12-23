package io.github.aindriub.dataprism.core.refusal;

import java.util.Objects;

/**
 * A configuration or declaration that is refused at startup by a module that cannot see the auto-configuration.
 * {@link #code()} is the stable machine-readable code and the message starts with {@code CODE: }. There is no cause.
 *
 * <p>{@link #where()} says what to fix: a source name and key, a file location and {@code tls:} key, a property
 * name, or the end of a class name where the class cannot be loaded or names no source; empty when there is
 * nothing to name. A file location of a YAML syntax error ends in {@code , at or after line N} where the parser
 * gave a line. It never holds a configured value. Extends
 * {@link IllegalArgumentException} so that callers who caught that before keep working.
 */
public final class StartupRefusalException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final String code;
    private final String where;

    public StartupRefusalException(String code, String where, String detail) {
        super(Objects.requireNonNull(code, "code") + ": " + Objects.requireNonNull(detail, "detail"));
        this.code = code;
        this.where = Objects.requireNonNull(where, "where");
    }

    /** The stable refusal code. */
    public String code() {
        return code;
    }

    /** What the refusal is about, with the line of a YAML syntax error; never a configured value. */
    public String where() {
        return where;
    }
}
