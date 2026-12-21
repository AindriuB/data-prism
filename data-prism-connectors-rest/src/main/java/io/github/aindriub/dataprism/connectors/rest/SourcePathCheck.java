package io.github.aindriub.dataprism.connectors.rest;

/** The dot-segment rule for a request's raw path; the same verdicts as the interface route's guard. */
final class SourcePathCheck {

    private SourcePathCheck() {
    }

    /** True if any segment is "." or "..", after decoding %2E (either case) for this test only. */
    static boolean hasDotSegment(String rawPath) {
        if (rawPath == null) {
            return false;
        }
        for (String segment : rawPath.split("/", -1)) {
            String decoded = segment.replaceAll("(?i)%2e", ".");
            if (decoded.equals(".") || decoded.equals("..")) {
                return true;
            }
        }
        return false;
    }
}
