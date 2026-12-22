package io.github.aindriub.dataprism.connectors.rest.declared;

import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;

/**
 * A startup refusal for a {@code @DataPrismSource} declaration. The message starts with its code and names
 * the class and the source, never a configured value.
 */
final class DeclaredSourceRefusal {

    static final String INVALID_DECLARED_SOURCE = "INVALID_DECLARED_SOURCE";
    static final String INVALID_SOURCE_NAME = "INVALID_SOURCE_NAME";
    static final String SOURCE_HEADER_NOT_ALLOWED = "SOURCE_HEADER_NOT_ALLOWED";
    static final String SOURCE_PATH_NOT_ALLOWED = "SOURCE_PATH_NOT_ALLOWED";
    static final String SOURCE_SUBJECT_NOT_ALLOWED = "SOURCE_SUBJECT_NOT_ALLOWED";
    static final String UNSUPPORTED_SOURCE_SETTING = "UNSUPPORTED_SOURCE_SETTING";
    static final String INVALID_SOURCE_URL = "INVALID_SOURCE_URL";
    static final String INVALID_SOURCE_TIMEOUT = "INVALID_SOURCE_TIMEOUT";

    private DeclaredSourceRefusal() {
    }

    /** @param where the source and key; empty where the caller does not know the source and {@link #at} adds it */
    static StartupRefusalException of(String code, String where, String message) {
        return new StartupRefusalException(code, where, message);
    }

    /** The same refusal, about {@code where}. */
    static StartupRefusalException at(String where, StartupRefusalException refusal) {
        return of(refusal.code(), where, refusal.getMessage().substring(refusal.code().length() + 2));
    }

    /** A refusal of one call, before anything is sent: the SPI type, so the fan-out gives the breaker no verdict. */
    static SourceCallRefusedException atCall(String code, String message) {
        return new SourceCallRefusedException(code, message);
    }
}
