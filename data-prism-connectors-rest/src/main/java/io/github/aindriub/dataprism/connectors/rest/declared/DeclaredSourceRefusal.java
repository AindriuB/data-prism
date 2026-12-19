package io.github.aindriub.dataprism.connectors.rest.declared;

/**
 * A startup refusal for a {@code @DataPrismSource} declaration. The message starts with its code and names
 * the class and the source, never a configured value. 279 gives startup refusals a shared type.
 */
final class DeclaredSourceRefusal {

    static final String INVALID_DECLARED_SOURCE = "INVALID_DECLARED_SOURCE";
    static final String INVALID_SOURCE_NAME = "INVALID_SOURCE_NAME";
    static final String SOURCE_HEADER_NOT_ALLOWED = "SOURCE_HEADER_NOT_ALLOWED";
    static final String SOURCE_PATH_NOT_ALLOWED = "SOURCE_PATH_NOT_ALLOWED";
    static final String UNSUPPORTED_SOURCE_SETTING = "UNSUPPORTED_SOURCE_SETTING";
    static final String INVALID_SOURCE_URL = "INVALID_SOURCE_URL";
    static final String INVALID_SOURCE_TIMEOUT = "INVALID_SOURCE_TIMEOUT";

    private DeclaredSourceRefusal() {
    }

    static IllegalStateException of(String code, String message) {
        return new IllegalStateException(code + ": " + message);
    }
}
