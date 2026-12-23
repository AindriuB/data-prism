package io.github.aindriub.dataprism.core.refusal;

import java.util.Objects;

/**
 * A configuration or declaration that is refused at startup by a module that cannot see the auto-configuration.
 * {@link #code()} is the stable machine-readable code and the message starts with {@code CODE: }. There is no cause.
 *
 * <p>{@link #where()} says what to fix: a source name and key, a file location and {@code tls:} key, a property
 * name, or the end of a class name where the class cannot be loaded or names no source; empty when there is
 * nothing to name. Where the startup probe of a declared source refuses with {@code INVALID_DECLARED_SOURCE}, the
 * source name is followed by the part at fault: {@code url}, {@code base-url}, {@code @PathVariable},
 * {@code @RequestParam Content-Type}, {@code @RequestBody Content-Type}, {@code @RequestBody constructor}, or
 * {@code startup probe} with the exception's class name in brackets where it has one. A file location ends in {@code , at or after line N} for a YAML syntax error where the parser
 * gave a line, and in {@code , key a.b.c} for a duplicate key, an alias, anchor or tag, or an unknown key at the
 * root of the file; a caller with no location gets {@code key a.b.c} alone. A key is shown as it is written, cut to
 * 64 characters, a filter in a {@code fields:} key included, so data does not belong in a key. Extends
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

    /** What the refusal is about, with the part, line or key at fault; a key is shown as it is written. */
    public String where() {
        return where;
    }
}
